package br.com.auth.service.risco;

/**
 * Combinação dos três modelos no escore de risco do ensemble (Eq. 1 do artigo):
 * S = 0,4·S_IF + 0,3·S_RF + 0,3·S_DL, com cada componente em [0, 1]
 * (0 = normal, 1 = altamente anômalo).
 */
public final class EnsembleRisco {

    public static final double PESO_ISOLATION_FOREST = 0.4;
    public static final double PESO_RANDOM_FOREST = 0.3;
    public static final double PESO_DEEP_LEARNING = 0.3;

    private EnsembleRisco() {
    }

    public static double combinar(double scoreIsolationForest, double scoreRandomForest, double scoreDeepLearning) {
        double risco = PESO_ISOLATION_FOREST * scoreIsolationForest
                + PESO_RANDOM_FOREST * scoreRandomForest
                + PESO_DEEP_LEARNING * scoreDeepLearning;
        return Math.max(0.0, Math.min(1.0, risco));
    }
}
