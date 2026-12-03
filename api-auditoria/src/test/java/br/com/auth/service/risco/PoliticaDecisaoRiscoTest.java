package br.com.auth.service.risco;

import br.com.auth.service.risco.PoliticaDecisaoRisco.Decisao;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PoliticaDecisaoRiscoTest {

    private final PoliticaDecisaoRisco politica = new PoliticaDecisaoRisco(0.3, 0.7);

    @ParameterizedTest
    @CsvSource({
        "0.0,   PERMITIR",
        "0.299, PERMITIR",
        "0.3,   EXIGIR_MFA",
        "0.5,   EXIGIR_MFA",
        "0.699, EXIGIR_MFA",
        "0.7,   BLOQUEAR",
        "1.0,   BLOQUEAR"
    })
    void aplicaAsTresFaixasComLimitesInclusivosNoInicioDaFaixa(double risco, Decisao esperada) {
        assertEquals(esperada, politica.decidir(risco));
    }

    @Test
    void semEscoreDeRiscoExigeMfa() {
        assertEquals(Decisao.EXIGIR_MFA, politica.decidir(null));
        assertEquals(Decisao.EXIGIR_MFA, politica.decidir(Double.NaN));
    }

    @Test
    void rejeitaLimiaresInconsistentes() {
        assertThrows(IllegalArgumentException.class, () -> new PoliticaDecisaoRisco(0.7, 0.3));
        assertThrows(IllegalArgumentException.class, () -> new PoliticaDecisaoRisco(0.5, 0.5));
        assertThrows(IllegalArgumentException.class, () -> new PoliticaDecisaoRisco(-0.1, 0.7));
        assertThrows(IllegalArgumentException.class, () -> new PoliticaDecisaoRisco(0.3, 1.1));
    }
}
