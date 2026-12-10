package br.com.auth.service;

import br.com.auth.config.HyperledgerFabricConfig;
import br.com.auth.dominio.entidades.TransacaoBlockchain;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.hyperledger.fabric.client.CommitStatusException;
import org.hyperledger.fabric.client.Contract;
import org.hyperledger.fabric.client.EndorseException;
import org.hyperledger.fabric.client.GatewayException;
import org.hyperledger.fabric.client.Status;
import org.hyperledger.fabric.client.SubmitException;
import org.hyperledger.fabric.client.SubmittedTransaction;
import org.hyperledger.fabric.protos.common.BlockchainInfo;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Operações no chaincode {@code auth-audit} da rede Hyperledger Fabric, via Fabric Gateway.
 *
 * <p>Em modo real toda gravação é endossada pelo peer, ordenada pelo orderer e só é dada como
 * confirmada quando o commit no bloco volta VALID. Em modo simulação (só para desenvolvimento)
 * as respostas trazem {@code "simulationMode": true} e IDs com prefixo {@code sim_}.</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "blockchain.enabled", havingValue = "true")
public class HyperledgerFabricService {

    /** Resultado de uma gravação: ID da transação no Fabric e bloco em que foi confirmada. */
    public record ResultadoTransacaoFabric(String txId, long numeroBloco, boolean simulado) {
    }

    private static final DateTimeFormatter ISO = DateTimeFormatter.ISO_LOCAL_DATE_TIME;

    private final HyperledgerFabricConfig config;
    private final ObjectMapper objectMapper = new ObjectMapper();
    /** Chamadas gRPC bloqueiam: ficam fora do ForkJoinPool comum. */
    private final ExecutorService executor = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "fabric-gateway");
        t.setDaemon(true);
        return t;
    });

    public boolean isModoSimulacao() {
        return config.isSimulationMode();
    }

    /**
     * Grava um evento de autenticação no ledger (registerAuthEvent) e espera o commit.
     * Lança exceção se a rede não estiver disponível ou a transação for inválida.
     */
    public CompletableFuture<ResultadoTransacaoFabric> submitAuthenticationTransaction(TransacaoBlockchain transacao) {
        return CompletableFuture.supplyAsync(() -> {
            if (config.isSimulationMode()) {
                String simulatedTxId = "sim_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
                log.info("[SIMULAÇÃO] Evento {} do usuário {} não foi gravado em ledger (txId simulado {})",
                        transacao.getTipoEvento(), transacao.getUsuarioId(), simulatedTxId);
                return new ResultadoTransacaoFabric(simulatedTxId, 0, true);
            }
            String timestamp = (transacao.getCriadoEm() != null ? transacao.getCriadoEm() : LocalDateTime.now()).format(ISO);
            return submeter("registerAuthEvent",
                    texto(transacao.getUsuarioId()),
                    texto(transacao.getUsuarioEmail()),
                    texto(transacao.getTipoEvento()),
                    texto(transacao.getDecisao()),
                    transacao.getPontuacaoRisco() != null ? transacao.getPontuacaoRisco().toString() : "",
                    texto(transacao.getEnderecoIp()),
                    texto(transacao.getLocalizacao()),
                    texto(transacao.getHashDados()),
                    timestamp);
        }, executor);
    }

    /** Evento consultado no ledger pelo ID da transação Fabric (JSON gravado pelo chaincode). */
    public CompletableFuture<String> queryTransaction(String transactionId) {
        return CompletableFuture.supplyAsync(() -> {
            if (config.isSimulationMode()) {
                return json(Map.of("transactionId", transactionId, "simulationMode", true,
                        "status", "SIMULADO", "network", "Hyperledger Fabric (simulação)"));
            }
            return consultar("queryAuthEvent", transactionId);
        }, executor);
    }

    /** Histórico de eventos de um usuário no ledger (mais recente primeiro). */
    public CompletableFuture<String> queryUserHistory(Long userId) {
        return CompletableFuture.supplyAsync(() -> {
            if (config.isSimulationMode()) {
                return json(Map.of("userId", userId, "simulationMode", true, "eventos", java.util.List.of()));
            }
            return consultar("queryUserHistory", String.valueOf(userId));
        }, executor);
    }

    /** Eventos do ledger entre dois instantes. */
    public CompletableFuture<String> queryTransactionsByPeriod(LocalDateTime inicio, LocalDateTime fim) {
        return CompletableFuture.supplyAsync(() -> {
            if (config.isSimulationMode()) {
                return json(Map.of("startDate", inicio.format(ISO), "endDate", fim.format(ISO),
                        "simulationMode", true, "eventos", java.util.List.of()));
            }
            return consultar("queryTransactionsByPeriod", inicio.format(ISO), fim.format(ISO));
        }, executor);
    }

    /** true se a transação existe no ledger. */
    public CompletableFuture<Boolean> verifyTransactionStatus(String transactionId) {
        return CompletableFuture.supplyAsync(() -> {
            if (config.isSimulationMode()) {
                return false; // simulação não grava nada: não há o que verificar
            }
            try {
                return Boolean.parseBoolean(consultar("verifyTransaction", transactionId));
            } catch (Exception e) {
                log.warn("Falha ao verificar a transação {} no Fabric: {}", transactionId, e.getMessage());
                return false;
            }
        }, executor);
    }

    /** Ping no chaincode: só é true se peer, canal e chaincode responderem. */
    public CompletableFuture<Boolean> testConnectivity() {
        return CompletableFuture.supplyAsync(this::pingSincrono, executor);
    }

    private boolean pingSincrono() {
        if (config.isSimulationMode() || !config.isGatewayDisponivel()) {
            return false;
        }
        try {
            return "pong".equals(consultar("ping"));
        } catch (Exception e) {
            log.warn("Fabric indisponível: {}", e.getMessage());
            return false;
        }
    }

    /** Estado real da conexão e do canal (altura do ledger via qscc). */
    public Map<String, Object> getNetworkInfo() {
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("network", "Hyperledger Fabric");
        info.put("channelName", config.getChannelName());
        info.put("chaincodeName", config.getChaincodeName());
        info.put("organizationMspId", config.getOrganizationMspId());
        info.put("peer", config.getPeerEndpoint());
        info.put("simulationMode", config.isSimulationMode());
        info.put("mode", config.isSimulationMode() ? "simulation" : "real");
        if (config.isSimulationMode()) {
            info.put("connected", false);
            info.put("description", "Modo simulação: nenhum evento é gravado em ledger");
            return info;
        }
        if (!config.isGatewayDisponivel()) {
            info.put("connected", false);
            info.put("erro", config.getErroInicializacao());
            return info;
        }
        boolean conectado = pingSincrono();
        info.put("connected", conectado);
        if (conectado) {
            try {
                byte[] bytes = config.getNetwork().getContract("qscc")
                        .evaluateTransaction("GetChainInfo", config.getChannelName());
                BlockchainInfo chainInfo = BlockchainInfo.parseFrom(bytes);
                info.put("blockHeight", chainInfo.getHeight());
                info.put("currentBlockHash", toHex(chainInfo.getCurrentBlockHash().toByteArray()));
            } catch (Exception e) {
                log.warn("Não foi possível obter a altura do canal: {}", e.getMessage());
            }
            try {
                info.put("estatisticas", objectMapper.readValue(consultar("getStatistics"), Map.class));
            } catch (Exception e) {
                log.warn("Não foi possível obter estatísticas do chaincode: {}", e.getMessage());
            }
        }
        return info;
    }

    /** Grava um evento personalizado no ledger e devolve o ID da transação Fabric. */
    public CompletableFuture<String> registerCustomEvent(String eventType, String eventData, String userId) {
        return CompletableFuture.supplyAsync(() -> {
            if (config.isSimulationMode()) {
                return "sim_event_" + UUID.randomUUID().toString().substring(0, 8);
            }
            return submeter("registerCustomEvent", texto(eventType), texto(eventData), texto(userId),
                    LocalDateTime.now().format(ISO)).txId();
        }, executor);
    }

    private ResultadoTransacaoFabric submeter(String funcao, String... argumentos) {
        Contract contract = contratoOuFalha();
        try {
            SubmittedTransaction submetida = contract.newProposal(funcao)
                    .addArguments(argumentos)
                    .build()
                    .endorse()
                    .submitAsync();
            Status status = submetida.getStatus();
            if (!status.isSuccessful()) {
                throw new IllegalStateException("Transação " + status.getTransactionId()
                        + " rejeitada na validação do bloco " + status.getBlockNumber() + ": " + status.getCode());
            }
            log.info("Fabric: {} confirmada no bloco {} (tx {})", funcao, status.getBlockNumber(), status.getTransactionId());
            return new ResultadoTransacaoFabric(status.getTransactionId(), status.getBlockNumber(), false);
        } catch (EndorseException | SubmitException | CommitStatusException e) {
            throw new IllegalStateException("Falha ao gravar " + funcao + " no Fabric: " + descrever(e), e);
        }
    }

    private String consultar(String funcao, String... argumentos) {
        Contract contract = contratoOuFalha();
        try {
            return new String(contract.evaluateTransaction(funcao, argumentos), StandardCharsets.UTF_8);
        } catch (GatewayException e) {
            throw new IllegalStateException("Falha ao consultar " + funcao + " no Fabric: " + descrever(e), e);
        }
    }

    private Contract contratoOuFalha() {
        if (!config.isGatewayDisponivel()) {
            throw new IllegalStateException("Gateway Fabric não configurado"
                    + (config.getErroInicializacao() != null ? ": " + config.getErroInicializacao() : ""));
        }
        return config.getContract();
    }

    private static String descrever(GatewayException e) {
        StringBuilder sb = new StringBuilder(String.valueOf(e.getStatus().getCode()));
        if (e.getStatus().getDescription() != null) {
            sb.append(" - ").append(e.getStatus().getDescription());
        }
        e.getDetails().forEach(d -> sb.append(" [").append(d.getAddress()).append(": ").append(d.getMessage()).append(']'));
        return sb.toString();
    }

    private static String texto(Object valor) {
        return valor == null ? "" : valor.toString();
    }

    private String json(Map<String, ?> mapa) {
        try {
            return objectMapper.writeValueAsString(mapa);
        } catch (Exception e) {
            return "{}";
        }
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    @PreDestroy
    public void cleanup() {
        executor.shutdown();
    }
}
