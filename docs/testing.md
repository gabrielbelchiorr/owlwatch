# Estratégia de testes

Não substituir PostgreSQL por H2: constraints, locks, timestamps e percentis precisam do dialeto real. Toda carga e falha é restrita ao laboratório; não usar serviços de terceiros.

| Camada | Cobertura existente | Limites |
| --- | --- | --- |
| Unitários Java | Política de conta, BCrypt, cadastro, limitador concorrente, matriz IPv4/IPv6/DNS, vetores RFC TOTP | Não equivalem a pentest |
| Transporte HTTP | Servidor local: timeout total, body cap, resposta/conteúdo, redirects recusados, demo negada em prod | TLS e firewall da hospedagem ainda precisam de ensaio |
| Integração PostgreSQL | Flyway V1–V5, sessão/CSRF/papéis/tenant, corrida no cadastro/claim/finalização, incidentes/histerese, manutenção, dedup, p95/filtros, retenção | CI usa PostgreSQL 17.11 via Testcontainers |
| Ciclo de identidade | Reset de uso único/revogação, verificação vinculada, convite e último ADMIN, MFA/replay/recuperação, credencial de telemetria, retry/scrub de outbox | Não cobre todas as condições temporais/rede |
| Web | Vitest/Testing Library: formulários, cliente HTTP/CSRF/erro, regressão de logout | Cobertura de componentes operacionais deve crescer conforme alterações |
| E2E desktop/mobile | Cadastro/login/auditoria/logout; monitor → falha → incidente → ACK → recuperação/timeline; SSE, e-mail Mailpit, MFA e visitante read-only | Parte da configuração usa API; não testa todos os formulários por UI |
| Simulador Python | HTTP loopback: transições/recuperação, 32 chamadas locais por burst e controle arbitrário negado | Porta efêmera, sem destinos externos |
| Operação | Scripts de backup/restore, smoke de leitura local, regras Prometheus e provisionamento Grafana | Resultado real e adaptações em validation.md; não é teste de capacidade |

## Comandos

```bash
cd apps/api
./mvnw test
./mvnw verify
```

`test` executa unitários. `verify` inclui `*IT` e PostgreSQL **17.11** via Testcontainers; Docker acessível é requisito. Integração não é pulada silenciosamente. Sem Docker, configurar explicitamente um PostgreSQL descartável chamado **owlwatch_test**; a suíte recusa outro nome:

```bash
OP_TEST_DB_URL=jdbc:postgresql://localhost:5432/owlwatch_test \
OP_TEST_DB_USERNAME=owlwatch OP_TEST_DB_PASSWORD=test-only-password ./mvnw verify
```

```bash
cd apps/web
npm ci
npm run build
npm test
npx playwright install --with-deps chrome
OP_TEST_DEMO=true npm run test:e2e
```

O E2E completo exige API em 8080 com profiles dev,demo, banco dedicado vazio `owlwatch_e2e`, simulador em 9090, Mailpit SMTP 1025/API 8025 e chave MFA fictícia. O workflow CI contém os valores de laboratório e a sequência. Playwright inicia Vite na porta 5173. `OP_BROWSER_EXECUTABLE` aceita caminho de Chrome Headless Shell local. Sem `OP_TEST_DEMO=true`, os quatro testes operacionais são explicitamente ignorados; os dois de identidade continuam.

## CI

Jobs API/Testcontainers + SBOM CycloneDX, build/test/audit npm, E2E com PostgreSQL/Mailpit/simulador e validação/build de containers. Actions fixadas por SHA, atualização por Dependabot. Roda a cada pull request e a cada push na main. Sem deploy nem credencial real. Os XMLs JUnit e o relatório Playwright são artifacts. SBOM é inventário, não scanner de vulnerabilidades Java.

## Carga curta reproduzível

Com API de laboratório e demo habilitada:

```bash
python3 scripts/load-smoke.py --requests 200 --concurrency 20 --output local-load.json
```

O script aceita somente localhost, no máximo mil requisições e vinte workers. Acessa a demo VIEWER e lê o dashboard; recusa alvo remoto. Mede erros e latências observadas no cliente. Não determina capacidade, SLA nem saturação do motor.

Para uma avaliação maior, executar em hardware registrado: 100 serviços simulados/30 s, concorrência de probes 8 e vinte sessões de leitura durante dez minutos. Medir CPU, heap, JDBC, backlog, atraso do scheduler, duplicatas e recuperação após indisponibilidade. Esse ensaio sustentado, perda de rede, queda do banco durante commit e testes com leitor de tela continuam pendentes.

## Formatação e manutenção

Web: `npm run format` e `npm run format:check` (Prettier 3.10.2). O CI verifica a formatação. Java usa indentação AOSP, quatro espaços, com google-java-format 2.0.0 e cleanups semânticos desativados. Com o all-deps.jar da [release oficial](https://github.com/google/google-java-format/releases/tag/v2.0.0):

```bash
python3 scripts/format-java.py --jar /caminho/google-java-format-2.0.0-all-deps.jar --check
```

Remover `--check` para formatar. Java 21 precisa estar em JAVA_HOME/PATH. O JAR da ferramenta não acompanha o projeto. Dependabot propõe atualizações Maven, npm, Actions e Dockerfiles; atualização exige revisão e CI, sem merge automático.

Simulador: `python3 -m unittest discover -s demo -p 'test_*.py' -v`. Os três testes sobem somente um servidor loopback descartável.


## Rodada de relatórios e acessibilidade

Resultado atual em [validation-2026-11-04.md](validation-2026-11-04.md). Além dos cenários anteriores, Playwright cobre os formulários operacionais com API real, axe em seis rotas e editor, impressão e demonstração guiada. `globalSetup` cria uma conta fictícia compartilhada pelos testes de formulários; MFA é desabilitado com código de recuperação no fim de cada fluxo. Não apontar a suíte para produção.

O conjunto completo requer uma instância de API de laboratório recém-iniciada: os cadastros também passam pelo limitador real. Para repetir a suíte após falhas de cadastro, reiniciar a API isolada; não desabilitar o controle do produto. Relatórios JSON/HTML ficam em test-results/playwright-report. Novos testes de componentes usam respostas simuladas e não são apresentados como E2E.

Para ensaiar interrupções com Docker, usar `scripts/operational_faults.py --allow-local-interruptions`; instruções e isolamento em operations.md. O mesmo roteiro foi verificado com adaptador nativo descartável em PostgreSQL 17.11. Isso amplia a evidência SQL anterior em PostgreSQL 16, mas não valida Testcontainers ou imagens Alpine.

## Testes adicionados na auditoria de 09/11

| Classe | Tipo | O que valida |
| --- | --- | --- |
| `shared/LoginAttemptThrottleTest` | Unit | Bloqueio por conta, normalização do e-mail, janela fixa, reset, evicção sob saturação e principal sem hash |
| `identity/LoginThrottleIT` | Integração | Tentativas distribuídas por 10 IPs bloqueiam a conta sem afetar outra; sessão sem hash de senha |
| `identity/ForwardedClientAddressIT` | Integração, servidor real | Atrás do proxy, cada cliente tem seu próprio balde de rate limit |
| `monitoring/MonitoringEngineTest` | Unit (Mockito) | `PROBE_CAPACITY` devolve o lease e nunca grava; falha real é gravada e cronometrada |
| `monitoring/EndpointPolicyTest` (ampliado) | Unit | Modo internet pública aceita DNS comum e recusa nomes internos, portas, query, credenciais e IPs privados |
| `operations/ReliabilityIT` | Integração | Falha/lentidão alternadas abrem incidente; edição cosmética preserva a sequência; release de lease; reabertura; incidente manual; nome do responsável; exclusão de serviço e autorização; retenção com backlog maior que um lote |
| `operations/AccessFlowsIT` | Integração | Convite cria conta com e-mail e papel do token; conta existente e senha fraca; verificação sem sessão; `readOnly` em `/auth/me` |
| `features/operations/Access.test.tsx` | Componente | Duração legível, convite com e sem conta, verificação pelo link e confirmação de exclusão |

Todos seguem o padrão existente: PostgreSQL real via Testcontainers, sem mocks de banco nos testes de integração.

## Canais, deploys e correções de 29/12

| Classe | Tipo | O que valida |
| --- | --- | --- |
| `notifications/infrastructure/ChannelSenderTest` | Unit com servidor local | Respostas do provedor, `Retry-After`, sem redirect, menções neutralizadas e formato das URLs |
| `operations/ChannelsAndChangesIT` | Integração | Alerta com causa, deploy e link; severidade; retries; segredo cifrado e isolamento; ingestão (token, tenant, duplicata, revogação, limite); mudanças antes do incidente; resolução de pausado/manual; lembretes; alerta de SLO |
| `monitoring/SafeHttpProbeTest` (ampliado) | Unit | Página maior que 32 KB é saudável; corpo sem fim não prende a checagem |
| `e2e/forms.spec.ts` (ampliado) | E2E | Token gerado na tela, deploy enviado sem sessão e exibido no incidente |

Nenhum teste envia mensagens a provedores reais: `owlwatch.channels-enabled` é `false` na base de testes. A aceitação do formato pelo Discord e pelo Slack só se comprova com um webhook real, pelo botão de teste.
