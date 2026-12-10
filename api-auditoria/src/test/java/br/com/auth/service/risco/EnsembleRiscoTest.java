package br.com.auth.service.risco;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EnsembleRiscoTest {

    @Test
    void aplicaOsPesosDaEquacaoUm() {
        // 0,4·1 + 0,3·0 + 0,3·0 = 0,4
        assertEquals(0.4, EnsembleRisco.combinar(1.0, 0.0, 0.0), 1e-9);
        // 0,4·0,5 + 0,3·0,2 + 0,3·0,8 = 0,2 + 0,06 + 0,24 = 0,5
        assertEquals(0.5, EnsembleRisco.combinar(0.5, 0.2, 0.8), 1e-9);
    }

    @Test
    void mantemOEscoreNoIntervaloDeZeroAUm() {
        assertEquals(1.0, EnsembleRisco.combinar(1.0, 1.0, 1.0), 1e-9);
        assertEquals(0.0, EnsembleRisco.combinar(0.0, 0.0, 0.0), 1e-9);
        assertEquals(1.0, EnsembleRisco.combinar(2.0, 2.0, 2.0), 1e-9);
    }
}
