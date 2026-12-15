# Rodada de 04/11/2026 · relatórios, acessibilidade e recuperação

Incrementos implementados e verificados localmente. O histórico da entrega anterior permanece em [validation.md](validation.md), com sua data original. Nenhum push, deploy, recurso pago ou serviço de produção foi usado.

## Resultado executado

| Verificação | Resultado | Limite da evidência |
| --- | --- | --- |
| Java unitário | **66 passaram**, zero falhas/erros/ignorados | Inclui CSV, fórmulas/Unicode/datas UTC e regressões de autorização durante queda do banco |
| Integração PostgreSQL | **32 passaram**, zero falhas/erros/ignorados | PostgreSQL **17.11 nativo**, Flyway V1–V3; exportações por tenant, papéis, filtros e limite de linhas |
| Componentes/cliente web | **20 passaram** | Cadastro/edição/erro/permissões, manutenção, convite, MFA, revisão, download, gráfico/teclado/gaps e redução de dados |
| Cenários no navegador | **12 cenários únicos aprovados ao final** | Desktop 1440 e mobile 390, ambos Chrome Headless Shell; API, PostgreSQL, simulador e Mailpit reais |
| Simulador Python | **3 passaram** | HTTP local, transições, pico limitado e controle arbitrário recusado |
| Ensaio de interrupções | **4 verificações passaram** | API encerrada abruptamente, lease/outbox, banco parado/readiness 503 e retomada sem duplicatas |
| TypeScript/Vite | **Build passou** | JS ~376 kB bruto / ~114 kB gzip; CSV/PDF não acrescentam dependência de produção |
| Acessibilidade automatizada | Sem violações detectadas nos estados verificados | Axe WCAG 2 A/AA e 2.1 AA em seis rotas VIEWER e editor ADMIN, desktop/mobile; não é certificação WCAG |
| Impressão/PDF | Geração passou; duas páginas de exemplo renderizadas e inspecionadas | Preview visual usa fixtures fictícias; E2E também gera PDF do incidente real do laboratório |
| Npm audit | **0 alertas retornados** | Resultado pontual JS; não substitui análise Java/imagens ou revisão independente |
| Formatação/configuração | Prettier, formatter Java, sintaxe Python, YAML e links locais verificados | Docker/CI remoto continuam separados |

São **133 testes/cenários únicos**: 66 unitários Java + 32 integração + 20 web + 12 navegador + 3 simulador, além das quatro verificações do ensaio operacional. Resumo em [test-results-2026-11-04.json](evidence/test-results-2026-11-04.json).

Os 12 cenários de navegador foram aprovados ao longo das execuções desta rodada, e **não em uma única execução ininterrupta**. A primeira execução completa terminou com nove aprovados e três falhas de seletores ambíguos. Após ajustes de escopo, dois passaram e dois encontraram outro seletor de combobox; a reexecução final dos quatro cenários afetados passou integralmente, sem ignorados/flaky. Detalhes sanitizados em [browser-2026-11-04.json](evidence/browser-2026-11-04.json).

## O que o browser realmente exercitou

- Cadastro/login, rotação de sessão/CSRF, auditoria, logout e demo somente leitura.
- Cadastro e edição de serviço pela interface; foco inicial; manutenção futura e cancelamento.
- Download CSV real e conteúdo de checagens saudáveis.
- Falha no simulador, incidente único, reconhecimento e comentário pela interface; recuperação confirmada por duas checagens.
- Revisão estruturada, relatório TXT e impressão/PDF.
- Convite, enrollment MFA, exibição única de códigos de recuperação e desativação autenticada do fator.
- Guia de entrevista durante cerca de dois minutos, com todas as etapas confirmadas por dados reais.
- Análise axe, ausência de overflow e contenção de foco/Shift+Tab/Tab/Escape no menu mobile.

Não houve mocks de API nesses E2E. Os testes de componentes usam respostas simuladas explicitamente; o preview visual de impressão usa fixtures para revisão de layout. A leitura manual com tecnologias assistivas continua pendente.

## Falha real encontrada e corrigida

Com um cookie autenticado, o filtro de sessão consultava o banco antes do Actuator. Quando o PostgreSQL caía, isso mascarava o readiness com erro de filtro. Agora GET/HEAD dos endpoints públicos de health não dependem da validação de usuário; o readiness informa 503 pela dependência real. Em rotas de negócio, indisponibilidade do repositório de autorização retorna 503 com Retry-After, mantém dados bloqueados e preserva a sessão para depois da recuperação. Revogação real continua retornando 401.

Testes unitários verificam fail-closed, preservação de sessão e correspondência exata dos caminhos de health. O ensaio nativo repetiu a queda e comprovou readiness 503 e retomada da coleta.

## Ensaio operacional

Executado em banco descartável `owlwatch_fault_test` e processo de API separado, com o mesmo roteiro de asserções de `scripts/operational_faults.py`:

1. Encerrar a API com lease de checagem persistido; reiniciar, exigir novo login e observar coleta após expiração do lease.
2. Confirmar preservação das mensagens pendentes na outbox. SMTP fica desabilitado neste ensaio, portanto isso não afirma entrega de e-mail.
3. Parar PostgreSQL e observar readiness 503 com o mesmo cliente autenticado.
4. Reiniciar o banco, observar novas checagens e confirmar zero resultados/agendamentos ou incidentes ativos duplicados.

Resultado em [operational-faults-2026-11-04.json](evidence/operational-faults-2026-11-04.json). Execuções intermediárias falharam durante a preparação nativa e na descoberta do problema de health; o resultado final foi obtido depois das correções, sem remover as asserções.

## Ambiente e adaptações

Java Temurin 21.0.13, Maven 3.9.12, Node 24.22.1, Chrome Headless Shell 156.0.8078.4 e Mailpit 1.33.0. PostgreSQL 17.11 obtido como bundle nativo de validação via Maven Central (`io.zonky.test.postgres`), com integridade conferida. Isso não é Testcontainers nem a imagem Alpine do Compose.

O sandbox executa como root e limita sockets Unix. Uma adaptação temporária de UID foi necessária apenas ao iniciar o PostgreSQL; conexões foram somente TCP/loopback. O ensaio passou a controlar diretamente o processo do banco para esperar seu término. Ferramentas, adaptador de UID, dumps, dados de banco e binários não acompanham os fontes. O ensaio Docker entregue não depende dessas adaptações.

JARs de execução foram recompostos dentro dos ambientes de teste após detectar uma cópia temporária incompleta do artefato. O ensaio de falhas e o browser usam diretórios/processos de validação separados.

## Pendências que permanecem

- Executar imagens/Compose e Testcontainers com PostgreSQL 17.11 no computador ou CI; não há daemon Docker neste sandbox.
- Observar o workflow completo no GitHub após Gabriel indicar o repositório. O job de containers inclui o novo ensaio descartável, mas não foi executado remotamente.
- Safari/iOS e leitor de tela reais, auditoria completa de acessibilidade e acessibilidade do PDF gerado por cada navegador.
- SMTP real, domínio/HTTPS, ingress/egress, análise independente de segurança, carga sustentada e operação cloud autorizada.

A publicação e qualquer custo dependem de aprovação. A validação local não publica a aplicação nem substitui os ensaios da infraestrutura final.
