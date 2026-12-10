package br.com.auth.service;

import br.com.auth.dominio.entidades.PerfilComportamentalIA;
import br.com.auth.dominio.interfaces.IServicoAnaliseComportamentalIA.DadosFeatures;
import br.com.auth.infraestrutura.repositorios.RepositorioPerfilComportamentalIA;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

@Service
@Slf4j
public class ServicoIsolationForest {

    @Autowired
    private RepositorioPerfilComportamentalIA repositorioPerfilIA;

    private List<IsolationTree> floresta;
    private static final int NUMERO_ARVORES = 100;
    private static final int TAMANHO_AMOSTRA = 256;
    private static final double CONSTANTE_EULER = 0.5772156649;
    private boolean modeloTreinado = false;

    /** Tamanho efetivo da subamostra de cada árvore (ψ em Liu et al., 2008), usado na normalização. */
    private int tamanhoSubamostra;

    /** Semente do sorteio: com a mesma semente e os mesmos dados, o modelo e os escores se repetem. */
    @Value("${ia.isolation-forest.semente:42}")
    private long semente = 42L;

    public Double calcularScore(DadosFeatures features) {
        if (!modeloTreinado) {
            log.warn("Modelo Isolation Forest não foi treinado. Usando score simulado.");
            return simularScore(features);
        }
        return calcularScoreVetor(converterFeaturesParaArray(features));
    }

    /**
     * Escore de anomalia de Liu et al. (2008): s(x, ψ) = 2^(−E[h(x)] / c(ψ)), em que E[h(x)] é a média
     * do comprimento do caminho nas árvores (com o ajuste c(n) nas folhas) e c(ψ) é o comprimento médio
     * de uma busca sem sucesso numa árvore binária com ψ pontos. s próximo de 1 indica anomalia;
     * bem abaixo de 0,5, ponto normal.
     */
    double calcularScoreVetor(double[] amostra) {
        double somaCaminhos = 0.0;
        for (IsolationTree arvore : floresta) {
            somaCaminhos += arvore.comprimentoCaminho(amostra);
        }
        double caminhoMedio = somaCaminhos / floresta.size();
        double normalizador = comprimentoMedioBuscaSemSucesso(tamanhoSubamostra);
        if (normalizador <= 0.0) {
            return 0.5;
        }
        return Math.pow(2, -caminhoMedio / normalizador);
    }

    /** c(n) = 2·H(n−1) − 2(n−1)/n, com H(i) ≈ ln(i) + γ; c(1) = 0 e c(2) = 1. */
    static double comprimentoMedioBuscaSemSucesso(int n) {
        if (n <= 1) {
            return 0.0;
        }
        if (n == 2) {
            return 1.0;
        }
        return 2.0 * (Math.log(n - 1.0) + CONSTANTE_EULER) - 2.0 * (n - 1.0) / n;
    }

    /** Treina a floresta sobre os vetores dados, com a semente configurada. */
    void treinarComDados(List<double[]> dadosTreinamento) {
        Random random = new Random(semente);
        tamanhoSubamostra = Math.min(TAMANHO_AMOSTRA, dadosTreinamento.size());
        List<IsolationTree> novaFloresta = new ArrayList<>();
        for (int i = 0; i < NUMERO_ARVORES; i++) {
            List<double[]> amostra = selecionarAmostraAleatoria(dadosTreinamento, tamanhoSubamostra, random);
            IsolationTree arvore = new IsolationTree(random);
            arvore.treinar(amostra);
            novaFloresta.add(arvore);
        }
        floresta = novaFloresta;
        modeloTreinado = true;
    }

    public void treinarModelo() {
        log.info("Iniciando treinamento do modelo Isolation Forest");

        try {
            List<double[]> dadosTreinamento;
            List<double[]> dadosReais = gerarDadosTreinamentoReais();
            int totalReais = dadosReais.size();
            int totalSimulados = 0;

            if (totalReais >= 50) {
                dadosTreinamento = dadosReais;
                log.info("Usando {} amostras reais do banco de dados para treinamento.", totalReais);
            } else {
                dadosTreinamento = new ArrayList<>(dadosReais);
                int amostrasSimuladasNecessarias = 200 - totalReais;
                List<double[]> dadosSimulados = gerarDadosTreinamentoSimulados(new Random(semente));
                // Pegar apenas a quantidade necessária de dados simulados
                totalSimulados = Math.min(amostrasSimuladasNecessarias, dadosSimulados.size());
                dadosTreinamento.addAll(dadosSimulados.subList(0, totalSimulados));
                log.info("Dados reais insuficientes ({} amostras). Suplementando com {} amostras simuladas. Total: {} amostras.",
                        totalReais, totalSimulados, dadosTreinamento.size());
            }

            treinarComDados(dadosTreinamento);
            log.info("Modelo Isolation Forest treinado com sucesso. {} árvores, subamostra de {}, semente {}. Dados reais: {}, Dados simulados: {}.",
                    NUMERO_ARVORES, tamanhoSubamostra, semente, totalReais, totalSimulados);

        } catch (Exception e) {
            log.error("Erro no treinamento do modelo Isolation Forest", e);
            throw new RuntimeException("Erro no treinamento do Isolation Forest", e);
        }
    }

    private List<double[]> gerarDadosTreinamentoReais() {
        List<double[]> dados = new ArrayList<>();

        try {
            List<PerfilComportamentalIA> perfis = repositorioPerfilIA.findAll();
            log.info("Encontrados {} perfis comportamentais no banco de dados.", perfis.size());

            for (PerfilComportamentalIA perfil : perfis) {
                double[] amostra = new double[14];

                // [0] horaAcesso
                if (perfil.getHoraDia() != null) {
                    amostra[0] = perfil.getHoraDia();
                } else if (perfil.getDataHoraAcesso() != null) {
                    amostra[0] = perfil.getDataHoraAcesso().getHour();
                } else {
                    amostra[0] = 12.0;
                }

                // [1] diaSemana
                amostra[1] = converterDiaSemanaParaNumero(perfil.getDiaSemana());

                // [2] frequenciaAcessoSemanal
                amostra[2] = perfil.getFrequenciaAcessoScore() != null ? perfil.getFrequenciaAcessoScore() * 10 : 5.0;

                // [3] ipJaUtilizado
                amostra[3] = (perfil.getTotalIpsDistintos() != null && perfil.getTotalIpsDistintos() <= 3) ? 1.0 : 0.0;

                // [4] dispositivoJaUtilizado
                amostra[4] = (perfil.getTotalDispositivosDistintos() != null && perfil.getTotalDispositivosDistintos() <= 2) ? 1.0 : 0.0;

                // [5] localizacaoJaUtilizada
                amostra[5] = perfil.getPadraoLocalizacaoScore() != null ? (perfil.getPadraoLocalizacaoScore() > 0.5 ? 1.0 : 0.0) : 1.0;

                // [6] distanciaLocalizacaoHabitualKm (não armazenado no perfil, default 0)
                amostra[6] = 0.0;

                // [7] diferencaHorarioHabitualHoras
                amostra[7] = perfil.getDesvioPadraoHorarios() != null ? perfil.getDesvioPadraoHorarios() : 0.0;

                // [8] tempoDesdeUltimoAcessoHoras (não armazenado, default 8)
                amostra[8] = 8.0;

                // [9] mediaSessoesDiarias
                amostra[9] = perfil.getMediaSessoesDiarias() != null ? perfil.getMediaSessoesDiarias() : 3.0;

                // [10] desvioPadraoHorarios
                amostra[10] = perfil.getDesvioPadraoHorarios() != null ? perfil.getDesvioPadraoHorarios() : 2.0;

                // [11] totalIpsDistintos
                amostra[11] = perfil.getTotalIpsDistintos() != null ? perfil.getTotalIpsDistintos() : 1;

                // [12] totalDispositivosDistintos
                amostra[12] = perfil.getTotalDispositivosDistintos() != null ? perfil.getTotalDispositivosDistintos() : 1;

                // [13] padroesNavegacaoScore
                amostra[13] = perfil.getSequenciaNavegacaoScore() != null ? perfil.getSequenciaNavegacaoScore() : 0.5;

                dados.add(amostra);
            }
        } catch (Exception e) {
            log.warn("Erro ao buscar dados reais do banco de dados. Retornando lista vazia.", e);
        }

        return dados;
    }

    private double converterDiaSemanaParaNumero(String diaSemana) {
        if (diaSemana == null) return 3.0;
        return switch (diaSemana.toUpperCase()) {
            case "SEGUNDA", "MONDAY" -> 1.0;
            case "TERCA", "TERÇA", "TUESDAY" -> 2.0;
            case "QUARTA", "WEDNESDAY" -> 3.0;
            case "QUINTA", "THURSDAY" -> 4.0;
            case "SEXTA", "FRIDAY" -> 5.0;
            case "SABADO", "SÁBADO", "SATURDAY" -> 6.0;
            case "DOMINGO", "SUNDAY" -> 7.0;
            default -> 3.0;
        };
    }

    public void ajustarComFeedback(PerfilComportamentalIA perfil, boolean acessoLegitimo) {
        log.debug("Ajustando modelo Isolation Forest com feedback para perfil: {}", perfil.getId());
        
        // Em uma implementação real, seria usado aprendizado online
        // Por enquanto, apenas log do feedback
        if (acessoLegitimo && perfil.getIsolationForestScore() > 0.7) {
            log.info("Falso positivo detectado no Isolation Forest - Score: {}", 
                perfil.getIsolationForestScore());
        } else if (!acessoLegitimo && perfil.getIsolationForestScore() < 0.3) {
            log.info("Falso negativo detectado no Isolation Forest - Score: {}", 
                perfil.getIsolationForestScore());
        }
    }

    private Double simularScore(DadosFeatures features) {
        // Score simulado baseado em algumas heurísticas
        double score = 0.0;
        
        // Penalizar horários incomuns
        if (features.horaAcesso() < 6 || features.horaAcesso() > 23) {
            score += 0.3;
        }
        
        // Penalizar fins de semana
        if (features.diaSemana() == 6 || features.diaSemana() == 7) {
            score += 0.2;
        }
        
        // Penalizar baixa frequência de acesso
        if (features.frequenciaAcessoSemanal() < 2.0) {
            score += 0.3;
        }
        
        // Penalizar novos IPs/dispositivos
        if (!features.ipJaUtilizado()) {
            score += 0.2;
        }
        
        if (!features.dispositivoJaUtilizado()) {
            score += 0.2;
        }
        
        // Adicionar ruído aleatório
        score += ThreadLocalRandom.current().nextGaussian() * 0.1;
        
        return Math.max(0.0, Math.min(1.0, score));
    }

    private double[] converterFeaturesParaArray(DadosFeatures features) {
        return new double[] {
            features.horaAcesso(),
            features.diaSemana(),
            features.frequenciaAcessoSemanal(),
            features.ipJaUtilizado() ? 1.0 : 0.0,
            features.dispositivoJaUtilizado() ? 1.0 : 0.0,
            features.localizacaoJaUtilizada() ? 1.0 : 0.0,
            features.distanciaLocalizacaoHabitualKm(),
            features.diferencaHorarioHabitualHoras(),
            features.tempoDesdeUltimoAcessoHoras(),
            features.mediaSessoesDiarias(),
            features.desvioPadraoHorarios(),
            features.totalIpsDistintos().doubleValue(),
            features.totalDispositivosDistintos().doubleValue(),
            features.padroesNavegacaoScore()
        };
    }

    private List<double[]> gerarDadosTreinamentoSimulados(Random random) {
        List<double[]> dados = new ArrayList<>();

        // Gerar 1000 amostras simuladas
        for (int i = 0; i < 1000; i++) {
            double[] amostra = new double[14];
            
            // Simular dados normais (80% dos casos)
            if (random.nextDouble() < 0.8) {
                amostra[0] = 8 + random.nextGaussian() * 3; // Hora normal de trabalho
                amostra[1] = 1 + random.nextInt(5); // Dias úteis
                amostra[2] = 5 + random.nextGaussian() * 2; // Frequência normal
                amostra[3] = 1.0; // IP conhecido
                amostra[4] = 1.0; // Dispositivo conhecido
                amostra[5] = 1.0; // Localização conhecida
                amostra[6] = random.nextGaussian() * 10; // Distância pequena
                amostra[7] = random.nextGaussian() * 2; // Diferença horária pequena
                amostra[8] = 1 + random.nextGaussian() * 8; // Tempo desde último acesso
                amostra[9] = 3 + random.nextGaussian() * 1; // Sessões por dia
                amostra[10] = 2 + random.nextGaussian() * 1; // Desvio padrão horários
                amostra[11] = 1 + random.nextInt(3); // Poucos IPs
                amostra[12] = 1 + random.nextInt(2); // Poucos dispositivos
                amostra[13] = 0.5 + random.nextGaussian() * 0.2; // Padrão navegação
            } else {
                // Simular dados anômalos (20% dos casos)
                amostra[0] = random.nextInt(24); // Qualquer hora
                amostra[1] = random.nextInt(7) + 1; // Qualquer dia
                amostra[2] = random.nextDouble() * 2; // Baixa frequência
                amostra[3] = random.nextDouble() < 0.3 ? 1.0 : 0.0; // IP possivelmente novo
                amostra[4] = random.nextDouble() < 0.3 ? 1.0 : 0.0; // Dispositivo possivelmente novo
                amostra[5] = random.nextDouble() < 0.3 ? 1.0 : 0.0; // Localização possivelmente nova
                amostra[6] = random.nextDouble() * 1000; // Distância grande
                amostra[7] = random.nextDouble() * 12; // Grande diferença horária
                amostra[8] = random.nextDouble() * 168; // Muito tempo desde último acesso
                amostra[9] = random.nextDouble() * 2; // Poucas sessões
                amostra[10] = random.nextDouble() * 12; // Alto desvio padrão
                amostra[11] = random.nextInt(10) + 1; // Muitos IPs
                amostra[12] = random.nextInt(5) + 1; // Muitos dispositivos
                amostra[13] = random.nextDouble(); // Padrão navegação aleatório
            }
            
            dados.add(amostra);
        }
        
        return dados;
    }

    /** Subamostra sem reposição (Liu et al., 2008). */
    private List<double[]> selecionarAmostraAleatoria(List<double[]> dados, int tamanho, Random random) {
        List<double[]> embaralhados = new ArrayList<>(dados);
        Collections.shuffle(embaralhados, random);
        return new ArrayList<>(embaralhados.subList(0, Math.min(tamanho, embaralhados.size())));
    }

    // Classe interna para representar uma árvore de isolamento
    private static class IsolationTree {
        private final Random random;
        private No raiz;
        private int alturaMaxima;

        IsolationTree(Random random) {
            this.random = random;
        }

        public void treinar(List<double[]> dados) {
            alturaMaxima = (int) Math.ceil(Math.log(dados.size()) / Math.log(2));
            raiz = construirArvore(dados, 0);
        }

        /** h(x): arestas até a folha mais c(n) da folha, que estima o caminho que faltou percorrer. */
        public double comprimentoCaminho(double[] amostra) {
            if (raiz == null) return 0.0;
            return calcularCaminho(amostra, raiz, 0);
        }

        private No construirArvore(List<double[]> dados, int profundidade) {
            if (dados.size() <= 1 || profundidade >= alturaMaxima) {
                return new No(dados.size());
            }

            int atributo = random.nextInt(dados.get(0).length);
            
            double min = dados.stream().mapToDouble(d -> d[atributo]).min().orElse(0.0);
            double max = dados.stream().mapToDouble(d -> d[atributo]).max().orElse(1.0);
            
            if (min >= max) {
                return new No(dados.size());
            }
            
            double divisor = min + random.nextDouble() * (max - min);
            
            List<double[]> esquerda = new ArrayList<>();
            List<double[]> direita = new ArrayList<>();
            
            for (double[] amostra : dados) {
                if (amostra[atributo] < divisor) {
                    esquerda.add(amostra);
                } else {
                    direita.add(amostra);
                }
            }
            
            No no = new No(atributo, divisor);
            no.esquerda = construirArvore(esquerda, profundidade + 1);
            no.direita = construirArvore(direita, profundidade + 1);
            
            return no;
        }

        private double calcularCaminho(double[] amostra, No no, int profundidade) {
            if (no.ehFolha()) {
                return profundidade + comprimentoMedioBuscaSemSucesso(no.tamanho);
            }

            if (amostra[no.atributo] < no.divisor) {
                return calcularCaminho(amostra, no.esquerda, profundidade + 1);
            } else {
                return calcularCaminho(amostra, no.direita, profundidade + 1);
            }
        }
    }

    // Classe interna para representar um nó da árvore
    private static class No {
        int atributo;
        double divisor;
        int tamanho;
        No esquerda;
        No direita;

        // Construtor para nó interno
        public No(int atributo, double divisor) {
            this.atributo = atributo;
            this.divisor = divisor;
        }

        // Construtor para folha
        public No(int tamanho) {
            this.tamanho = tamanho;
            this.atributo = -1;
        }

        public boolean ehFolha() {
            return atributo == -1;
        }
    }
} 