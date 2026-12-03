package br.com.auth.service.risco;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Converte o escore de risco do ensemble em uma das três decisões do artigo:
 * risco &lt; limiar de MFA → PERMITIR; até o limiar de bloqueio → EXIGIR_MFA;
 * a partir do limiar de bloqueio → BLOQUEAR.
 *
 * <p>Os limiares (padrão 0,3 e 0,7) são parâmetros de projeto, não valores calibrados.
 * Sem escore de risco (falha da IA), a decisão é EXIGIR_MFA: o login não passa sem
 * verificação adicional.
 */
@Component
public class PoliticaDecisaoRisco {

    public enum Decisao {
        PERMITIR,
        EXIGIR_MFA,
        BLOQUEAR
    }

    private final double limiarMfa;
    private final double limiarBloqueio;

    public PoliticaDecisaoRisco(
            @Value("${auth.risco.limiar-mfa:0.3}") double limiarMfa,
            @Value("${auth.risco.limiar-bloqueio:0.7}") double limiarBloqueio) {
        if (limiarMfa < 0.0 || limiarBloqueio > 1.0 || limiarMfa >= limiarBloqueio) {
            throw new IllegalArgumentException(String.format(
                    "Limiares de risco inválidos: exige 0 <= limiar-mfa < limiar-bloqueio <= 1 (recebido %.2f e %.2f)",
                    limiarMfa, limiarBloqueio));
        }
        this.limiarMfa = limiarMfa;
        this.limiarBloqueio = limiarBloqueio;
    }

    public Decisao decidir(Double risco) {
        if (risco == null || risco.isNaN()) {
            return Decisao.EXIGIR_MFA;
        }
        if (risco >= limiarBloqueio) {
            return Decisao.BLOQUEAR;
        }
        if (risco >= limiarMfa) {
            return Decisao.EXIGIR_MFA;
        }
        return Decisao.PERMITIR;
    }

    public double getLimiarMfa() {
        return limiarMfa;
    }

    public double getLimiarBloqueio() {
        return limiarBloqueio;
    }
}
