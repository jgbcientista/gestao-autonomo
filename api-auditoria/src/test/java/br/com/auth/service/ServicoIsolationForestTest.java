package br.com.auth.service;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ServicoIsolationForestTest {

    /** 500 pontos normais em torno da origem, em 3 dimensões. */
    private static List<double[]> nuvemNormal() {
        Random random = new Random(7);
        List<double[]> dados = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            dados.add(new double[]{random.nextGaussian(), random.nextGaussian(), random.nextGaussian()});
        }
        return dados;
    }

    private static ServicoIsolationForest treinado() {
        ServicoIsolationForest servico = new ServicoIsolationForest();
        servico.treinarComDados(nuvemNormal());
        return servico;
    }

    @Test
    void cDeNSegueLiuEtAl() {
        assertEquals(0.0, ServicoIsolationForest.comprimentoMedioBuscaSemSucesso(1), 1e-12);
        assertEquals(1.0, ServicoIsolationForest.comprimentoMedioBuscaSemSucesso(2), 1e-12);
        // c(256) = 2(ln 255 + γ) − 2·255/256 ≈ 10,2448
        assertEquals(10.2448, ServicoIsolationForest.comprimentoMedioBuscaSemSucesso(256), 1e-3);
    }

    @Test
    void pontoNormalFicaAbaixoDoPisoAntigoEOutlierFicaAlto() {
        ServicoIsolationForest servico = treinado();
        double normal = servico.calcularScoreVetor(new double[]{0.0, 0.0, 0.0});
        double outlier = servico.calcularScoreVetor(new double[]{8.0, -8.0, 8.0});

        // A versão anterior nunca devolvia menos de 2^(−8/10,24) ≈ 0,58
        assertTrue(normal < 0.5, "ponto no centro da nuvem deveria ter escore < 0,5, veio " + normal);
        assertTrue(outlier > 0.65, "ponto isolado deveria ter escore > 0,65, veio " + outlier);
        assertTrue(outlier - normal > 0.2, "o modelo deveria separar normal e outlier");
    }

    @Test
    void mesmaSementeMesmoEscore() {
        double[] x = {1.5, -0.3, 0.8};
        assertEquals(treinado().calcularScoreVetor(x), treinado().calcularScoreVetor(x), 0.0);
    }
}
