# Resposta aos revisores — SBESC 2026, artigo #33972

**Título:** Autonomous Contextual Authentication for Web Applications Combining an AI Ensemble and Permissioned Blockchain Auditing
**Decisão:** rejeitado em 24/09/2026
**Versão revisada:** `docs/artigo-revisao/artigo-v2-en.tex` (e `-pt.tex`), com PDFs
**Experimentos novos:** `docs/experimentos-revisao.py` → `docs/artefatos-modelos/experimentos-revisao.json`

> Nota: o texto original das avaliações não está no repositório. As críticas abaixo foram resumidas a partir de `RASTREABILIDADE-REVISOES.md`. Para citar os revisores literalmente, cole o texto do JEMS em cada item.

Agradecemos aos dois revisores pela leitura cuidadosa. O revisor 1, em especial, baixou o repositório e executou o código, e isso mostrou divergências reais entre o texto e o artefato. Conferimos o artigo inteiro contra o código, linha a linha. A versão 2 passou a separar o que está **implementado e medido** do que é **projeto**, e acrescenta cinco experimentos novos (Tabelas V a VIII). Também retiramos afirmações sem sustentação que os revisores não chegaram a apontar (ver o fim deste documento).

---

## Revisor 1 (confiança alta, Strong Reject)

**1.1 — A camada de blockchain não existe no artefato:** as dependências do Fabric estão comentadas, o `HyperledgerFabricService` é simulado e o registro vai para o PostgreSQL.

O revisor tem razão. Conferimos no código e confirmamos as três observações. Na v2, a camada de auditoria é apresentada como **projeto**, e não como resultado:
- no resumo, nas contribuições, nas Seções V e VII e na conclusão;
- no novo parágrafo "Prototype status" da Seção III, que descreve o que o protótipo faz hoje: decisões persistidas em tabela relacional, com um encadeamento de hash cuja verificação de integridade ainda não funciona;
- nas Tabelas I e II, onde a coluna de auditoria passou de ✓ para "Des." (projetado, não implementado).

Retiramos toda alegação de imutabilidade ou de validação da cadeia.

**1.2 — Frases da Seção VII sem suporte:** testes de imutabilidade, validação criptográfica, "poucas centenas de ms com registro", Keycloak validado, ELK/Grafana.

Todas foram removidas. A única latência reportada agora é a da inferência *offline*, decomposta e medida em execução sequencial: 4,0 ms (IF) + 29,2 ms (RF) + 0,05 ms (MLP). O texto declara explicitamente o que não foi medido. O Keycloak aparece como perfil opcional de configuração, sem uso no deployment atual.

**1.3 — Para um full paper:** Fabric real com pelo menos duas organizações, latência de commit, vazão e teste de adulteração.

Concordamos que esse é o caminho para um artigo completo. Na v2, o experimento aparece como próximo passo, na Seção V e na conclusão, e não como contribuição. *Ainda não executado; depende da implantação da rede Fabric (ver Pendências).*

**1.4 — As bandas 0,3/0,7 nunca foram avaliadas, e o limiar único de 0,54 cai dentro da faixa de MFA.**

Procede. A v2 avalia a decisão em três faixas, na nova **Tabela V** (2×3, conjunto de teste):

| | Permitir | MFA | Bloquear |
|---|---|---|---|
| Legítimos | 97,3% | 2,6% | 0,1% |
| Ataques | 7,3% | 30,1% | 62,5% |

Isso dá taxa de atrito de 2,7% e passagem silenciosa de 7,3%. O texto (Seção IV) passa a dizer que 0,3 e 0,7 são parâmetros de projeto, não calibrados. O modelo de ameaças agora declara que a faixa de MFA pressupõe que o adversário não tem o segundo fator.

Sobre os números do revisor (11,3% liberados e 47,6% bloqueados): com o dataset publicado e a mesma divisão treino/teste, o nosso pipeline reproduz F1 = 0,802 e dá 7,3% e 62,5%. A diferença provavelmente vem da versão do scikit-learn (o revisor usou a 1.8). Para eliminar essa fonte de divergência, vamos fixar as versões das bibliotecas em `docs/requirements.txt` e informá-las no artigo.

**1.5 — A Eq. (1) e as bandas não correspondem ao `ServicoScoreConfianca`** (0,4 H + 0,3 IA + 0,2 R + 0,1 X).

Procede. Os modelos avaliados na Seção VI são os do pipeline Python *offline*, e o protótipo Java usa outro conjunto de 14 atributos. O código foi alinhado (commits `7f39425` e `bab6fe1`, integrados ao `main` em 10/12): o login aplica a Eq. (1) e as três faixas, e o bloqueio responde 403 e fica registrado na trilha de auditoria (`LOGIN_BLOCKED_RISK`). O teste de 09/12, com o sistema em execução, confirmou as três saídas. *Os modelos em Java ainda não estão calibrados*: com os limiares 0,3/0,7, todas as tentativas, habituais ou atípicas, caíram na faixa de MFA (risco de 0,41 a 0,52), porque os dados simulados do treino não correspondem aos atributos calculados no login. A Seção III da v2 diz isso.

**1.6 — Os rótulos não foram "revisados por especialistas".**

Corrigido. O rótulo é o ramo do gerador que produziu o registro, e a v2 diz isso na metodologia.

**1.7 — As distribuições não foram "observadas em produção".**

Corrigido. São constantes escolhidas pelos autores, e a proporção 95/5 é declarada como hipótese de trabalho.

**1.8 — A hora "circular" é, na verdade, uma gaussiana truncada.**

Corrigido nas Seções IV e VI.

**1.9 — O MLP não tem dropout.**

Corrigido no texto e na tabela de hiperparâmetros.

**1.10 — A validação cruzada foi feita no dataset inteiro, sem seleção de hiperparâmetros e reaproveitando o limiar.**

Procede. A validação cruzada foi refeita **só no conjunto de treino**: o normalizador, os modelos e o limiar são reajustados em cada fold. O resultado, F1 = 80,3% ± 1,3% e AUC = 0,990 ± 0,002, substitui a CV antiga no texto e na Tabela IV.

**1.11 — A perturbação atinge de 2 a 4 atributos, não 5.**

Corrigido.

**1.12 — A inferência é sequencial, não paralela.**

Corrigido. A latência reportada é a soma sequencial (item 1.2).

**1.13 — As anomalias brandas dos registros legítimos usam as mesmas faixas dos ataques.**

Procede. Agora está declarado no texto como limitação do gerador.

**1.14 — O ruído em atributos categóricos produz valores implausíveis** (ASN = 0,94, velocidade negativa).

Procede, e foi declarado. Para medir o efeito, rodamos uma variante do gerador sem ruído em categóricas e contagens: F1 = 0,809, AUC = 0,992 e passagem silenciosa de 6,9%. Os valores implausíveis não inflavam as métricas; a variante sem eles chega a ser ligeiramente melhor.

**1.15 — Publicar os hiperparâmetros.**

Feito: nova tabela de hiperparâmetros dos três modelos e do ensemble.

**1.16 — A ref. [12] (TypeFormer) está na Neural Computing and Applications, 36:18531–18545, 2024.**

Corrigida, com a lista completa de autores.

**1.17 — (comentário positivo) O ensemble ganha cerca de 3 pontos de F1 sobre o melhor modelo isolado.**

Reproduzido na nova **Tabela VI**:
- F1: IF 0,767 · RF 0,775 · MLP 0,774 · ensemble 0,802;
- FPR: de 1,15% para 0,84%;
- PR-AUC: de 0,86 para 0,90.

---

## Revisor 2 (confiança baixa, Borderline; aceitaria como short paper ou pôster)

**2.1 — Dados sintéticos e rotulagem circular.**

Concordamos. A circularidade (rótulo = ramo do gerador) agora está explícita na metodologia, e não só nas Limitações. O artigo afirma apenas o que os dados sintéticos permitem: comparar configurações entre si, sem estimar o desempenho em produção. *A validação com dados reais continua como trabalho futuro.*

**2.2 — Testar outras proporções além de 95/5.**

Feito, na nova **Tabela VII**. A AUC fica estável (0,99), mas com 1% de ataques o F1 cai para 0,63 e a passagem silenciosa sobe para 24,0%. O resultado entrou na discussão: em bases muito desbalanceadas, o limiar precisa ser recalibrado.

**2.3 — Testar outros pesos do escore.**

Feito: 66 combinações de pesos. O F1 vai de 0,767 a 0,820, e os pesos usados (0,4/0,3/0,3) ficam em 19.º lugar. As melhores combinações dão 0,6 a 0,8 à Isolation Forest e quase nada à rede neural. Reportamos isso como **análise de sensibilidade**, e não como nova escolha de pesos, porque escolher os pesos pelo conjunto de teste seria ajustá-los ao teste. *Pendente: escolher os pesos numa partição de validação separada e só então medir no teste.*

**2.4 — Desempenho do blockchain sob carga.**

O texto da v2 declara que isso não foi medido. *Depende da rede Fabric real (item 1.3).*

**2.5 — Robustez contra evasão por um atacante que conhece os 14 atributos.**

Feito, na nova **Tabela VIII**. O atacante substitui os atributos que controla por valores legítimos:
- imitando horário e ritmo, o recall cai de 77,6% para 50,7%;
- com proxy residencial, cai para 18,0%;
- com navegador anti-detecção, cai para 2,9%.

É a limitação mais importante do trabalho. Entrou como quarta limitação e no resumo. *Pendente: incluir atributos difíceis de forjar e defesas contra evasão.*

---

## Correções adicionais, por auditoria própria do código

Os revisores não apontaram estes pontos, mas os encontramos ao conferir o texto contra o repositório.
- **Alegações removidas, porque nada disso existe no repositório:**
  - microsserviço REST de IA em produção com fallback;
  - retreinamento periódico;
  - versionamento e rollback de modelos;
  - ambiente Docker/Kubernetes do experimento.
- **Afirmações de robustez sem medição, trocadas por afirmações sustentadas pelos números:**
  - "aumenta a robustez a zero-day";
  - "degrada de forma graciosa";
  - "detectou credential stuffing e sequestro de sessão".

---

## Pendências antes de submeter de novo

| Item | O que falta | Origem |
|---|---|---|
| A | Rede Fabric real (≥ 2 organizações), latência de commit, vazão e teste de adulteração | 1.3, 2.4 |
| B | ~~Alinhar o protótipo Java com a Eq. (1) e as três faixas~~ Feito (commit `7f39425`, integrado ao `main` em 10/12). Falta calibrar os modelos em Java (item K da planilha) | 1.5 |
| C | Escolher os pesos do ensemble numa partição de validação | 2.3 |
| D | Fixar as versões das bibliotecas (scikit-learn etc.) e informá-las no artigo | 1.4 |
| E | Corrigir os defeitos do protótipo encontrados na auditoria (abaixo) | auditoria |
| F | Revisar a Seção III: a lista das cinco camadas e o fluxo operacional ainda estão no presente ("ensuring traceability and non-repudiation", "the outcome is recorded on the blockchain") antes do parágrafo "Prototype status". Usar o condicional ou "is designed to" | 1.1 |
| G | Definir o próximo evento e o formato (artigo completo, curto ou *work in progress*) | 2 |

**Defeitos do protótipo (item E), que não entram no artigo:**
- `ServicoDeepLearning`: o backpropagation só atualiza a camada de saída e usa a entrada bruta em vez das ativações ocultas.
- ~~`determinarDecisao()` nunca é chamada; nenhum login é bloqueado por risco.~~ Corrigido no commit `7f39425`: o método morto saiu e o login aplica a `PoliticaDecisaoRisco`, com bloqueio auditado.
- ~~`ServicoIsolationForest`: o escore nunca fica abaixo de ≈0,58 (profundidade limitada a 8, normalização por c(256) sem a correção c(n) nas folhas) e muda a cada execução.~~ Corrigido no commit `bab6fe1`, conforme Liu et al. (2008), com semente fixa. Continua pendente: o treino usa dados simulados que não correspondem aos atributos do login.
- `BloqueioAutomaticoService` é `@Scheduled`, mas não há `@EnableScheduling`.
- `BlockchainService` sobrescreve o hash encadeado; o timestamp usado no hash não é armazenado; há condição de corrida por causa do `@Async`.
- ~~`/api/v1/mfa/validar` emite JWT só com e-mail e código TOTP, sem vínculo com a senha verificada antes.~~ Corrigido no commit `4ae153d` (28/09): o MFA agora exige um desafio de uso único, emitido após a senha válida.
- Tentativas de login com falha não são contadas nem auditadas.
