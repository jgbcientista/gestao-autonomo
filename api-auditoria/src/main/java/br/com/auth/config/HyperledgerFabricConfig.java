package br.com.auth.config;

import io.grpc.ChannelCredentials;
import io.grpc.Grpc;
import io.grpc.InsecureChannelCredentials;
import io.grpc.ManagedChannel;
import io.grpc.TlsChannelCredentials;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.hyperledger.fabric.client.Contract;
import org.hyperledger.fabric.client.Gateway;
import org.hyperledger.fabric.client.Hash;
import org.hyperledger.fabric.client.Network;
import org.hyperledger.fabric.client.identity.Identities;
import org.hyperledger.fabric.client.identity.Identity;
import org.hyperledger.fabric.client.identity.Signer;
import org.hyperledger.fabric.client.identity.Signers;
import org.hyperledger.fabric.client.identity.X509Identity;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Conexão com a rede Hyperledger Fabric pelo Fabric Gateway (peer 2.4+, gRPC).
 *
 * <p>Com {@code blockchain.hyperledger.simulation-mode=false} (padrão do profile prod) abre um canal gRPC
 * com TLS até o peer e assina as transações com a identidade X.509 da organização. Não há fallback para
 * simulação: se a rede estiver fora, as transações ficam PENDENTES no banco e são reenviadas depois.</p>
 *
 * <p>Com {@code simulation-mode=true} (profile dev) nada é conectado e o {@code HyperledgerFabricService}
 * responde em modo simulação, identificado como tal em todas as respostas.</p>
 */
@Slf4j
@Getter
@Configuration
@ConditionalOnProperty(value = "blockchain.enabled", havingValue = "true")
public class HyperledgerFabricConfig {

    @Value("${blockchain.hyperledger.channel:mychannel}")
    private String channelName;

    @Value("${blockchain.hyperledger.chaincode:auth-audit}")
    private String chaincodeName;

    @Value("${blockchain.hyperledger.organization:Org1MSP}")
    private String organizationMspId;

    /** host:porta do peer (gateway). */
    @Value("${blockchain.hyperledger.peer:localhost:7051}")
    private String peerEndpoint;

    /** Nome que consta no certificado TLS do peer, quando o endpoint é outro (ex.: localhost). */
    @Value("${blockchain.hyperledger.peer-host-alias:peer0.org1.example.com}")
    private String peerHostAlias;

    @Value("${blockchain.hyperledger.tls-enabled:true}")
    private boolean tlsEnabled;

    /** CA TLS do peer (PEM). */
    @Value("${blockchain.hyperledger.tls-cert-path:}")
    private String tlsCertPath;

    /** Certificado X.509 do usuário (arquivo PEM ou diretório signcerts). */
    @Value("${blockchain.hyperledger.certificate-path:}")
    private String certificatePath;

    /** Chave privada do usuário (arquivo PEM ou diretório keystore). */
    @Value("${blockchain.hyperledger.private-key-path:}")
    private String privateKeyPath;

    @Value("${blockchain.hyperledger.simulation-mode:true}")
    private boolean simulationMode;

    @Value("${blockchain.hyperledger.evaluate-timeout-seconds:5}")
    private long evaluateTimeoutSeconds;

    @Value("${blockchain.hyperledger.endorse-timeout-seconds:15}")
    private long endorseTimeoutSeconds;

    @Value("${blockchain.hyperledger.submit-timeout-seconds:5}")
    private long submitTimeoutSeconds;

    @Value("${blockchain.hyperledger.commit-timeout-seconds:60}")
    private long commitTimeoutSeconds;

    private ManagedChannel grpcChannel;
    private Gateway gateway;
    private Network network;
    private Contract contract;
    /** Motivo pelo qual o gateway não foi criado (configuração/arquivos), para diagnóstico. */
    private String erroInicializacao;

    @PostConstruct
    public void initialize() {
        log.info("Hyperledger Fabric: canal={}, chaincode={}, MSP={}, peer={} (alias {}), simulação={}",
                channelName, chaincodeName, organizationMspId, peerEndpoint, peerHostAlias, simulationMode);
        if (simulationMode) {
            log.warn("Hyperledger Fabric em MODO SIMULAÇÃO: nada é gravado em ledger. "
                    + "Use blockchain.hyperledger.simulation-mode=false para a rede real.");
            return;
        }
        try {
            connect();
            log.info("Gateway Fabric criado para {} (a conexão gRPC é estabelecida no primeiro uso)", peerEndpoint);
        } catch (Exception e) {
            erroInicializacao = e.getMessage();
            log.error("Não foi possível criar o gateway Fabric: {}. Eventos ficarão pendentes até a configuração ser corrigida.",
                    e.getMessage());
        }
    }

    private void connect() throws IOException, java.security.cert.CertificateException, java.security.InvalidKeyException {
        X509Certificate certificate;
        try (Reader reader = Files.newBufferedReader(resolverArquivo(certificatePath, "certificado do usuário"))) {
            certificate = Identities.readX509Certificate(reader);
        }
        PrivateKey privateKey;
        try (Reader reader = Files.newBufferedReader(resolverArquivo(privateKeyPath, "chave privada do usuário"))) {
            privateKey = Identities.readPrivateKey(reader);
        }
        Identity identity = new X509Identity(organizationMspId, certificate);
        Signer signer = Signers.newPrivateKeySigner(privateKey);

        ChannelCredentials credentials = tlsEnabled
                ? TlsChannelCredentials.newBuilder()
                    .trustManager(resolverArquivo(tlsCertPath, "CA TLS do peer").toFile())
                    .build()
                : InsecureChannelCredentials.create();

        var channelBuilder = Grpc.newChannelBuilder(peerEndpoint, credentials);
        if (peerHostAlias != null && !peerHostAlias.isBlank()) {
            channelBuilder.overrideAuthority(peerHostAlias);
        }
        grpcChannel = channelBuilder.build();

        gateway = Gateway.newInstance()
                .identity(identity)
                .signer(signer)
                .hash(Hash.SHA256)
                .connection(grpcChannel)
                .evaluateOptions(o -> o.withDeadlineAfter(evaluateTimeoutSeconds, TimeUnit.SECONDS))
                .endorseOptions(o -> o.withDeadlineAfter(endorseTimeoutSeconds, TimeUnit.SECONDS))
                .submitOptions(o -> o.withDeadlineAfter(submitTimeoutSeconds, TimeUnit.SECONDS))
                .commitStatusOptions(o -> o.withDeadlineAfter(commitTimeoutSeconds, TimeUnit.SECONDS))
                .connect();
        network = gateway.getNetwork(channelName);
        contract = network.getContract(chaincodeName);
    }

    /** Aceita arquivo ou diretório (MSP do cryptogen/CA: signcerts/ e keystore/ com um único arquivo). */
    private static Path resolverArquivo(String caminho, String descricao) throws IOException {
        if (caminho == null || caminho.isBlank()) {
            throw new IOException("caminho do " + descricao + " não configurado");
        }
        Path path = Path.of(caminho);
        if (Files.isDirectory(path)) {
            try (Stream<Path> arquivos = Files.list(path)) {
                return arquivos.filter(Files::isRegularFile).sorted().findFirst()
                        .orElseThrow(() -> new IOException("diretório do " + descricao + " vazio: " + caminho));
            }
        }
        if (!Files.isRegularFile(path)) {
            throw new IOException(descricao + " não encontrado: " + caminho);
        }
        return path;
    }

    /** true quando há gateway real configurado (não diz se o peer está respondendo agora). */
    public boolean isGatewayDisponivel() {
        return !simulationMode && contract != null;
    }

    @PreDestroy
    public void close() {
        if (gateway != null) {
            gateway.close();
        }
        if (grpcChannel != null) {
            grpcChannel.shutdown();
            try {
                if (!grpcChannel.awaitTermination(5, TimeUnit.SECONDS)) {
                    grpcChannel.shutdownNow();
                }
            } catch (InterruptedException e) {
                grpcChannel.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
    }
}
