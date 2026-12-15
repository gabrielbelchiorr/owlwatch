# Owlwatch

**Visibilidade para sua operação.** Plataforma de monitoramento HTTP, gestão de incidentes e confiabilidade, com Java 21/Spring Boot e React/TypeScript.

Projeto de portfólio de Gabriel Belchior. A versão operacional amplia a fundação com checagens seguras, histórico, dashboard/SSE, incidentes, runbooks, manutenção, alertas, SLOs, MFA, recuperação de acesso, equipes e demo isolada.

## Começar localmente

Pré-requisitos: Docker Desktop/Engine com Compose, Python 3 para gerar segredos locais e conexão para baixar imagens. Nenhuma conta cloud ou recurso pago é necessário.

```bash
cp .env.example .env
python3 scripts/dev_secrets.py
docker compose -f compose.yaml -f compose.demo.yaml -f compose.observability.yaml --profile full up --build
```

PowerShell: usar `Copy-Item .env.example .env` e `python scripts/dev_secrets.py`; o comando Docker é o mesmo. Abra:

| Endereço | Uso |
| --- | --- |
| http://localhost:3000 | Owlwatch: criar workspace ou explorar demo VIEWER |
| http://localhost:8025 | Mailpit: caixa de e-mail **exclusiva do laboratório local** |
| http://localhost:3001 | Grafana, usuário `owlwatch`, senha no arquivo local gerado `.secrets/grafana_password` |
| http://localhost:9090 | Prometheus local |
| http://localhost:8080/actuator/health/readiness | Readiness da API e PostgreSQL |

Os serviços estão vinculados a localhost. O alvo simulador não publica uma porta e fica em rede Docker `internal`. A configuração é de laboratório; não publicar esses overlays na internet.

Crie uma conta fictícia, confirme o e-mail via Mailpit, ative e-mail em Equipe e segurança e cadastre **`demo:checkout`** como endpoint. No laboratório esse alias admite intervalo de 5 s. Destinos HTTP normais exigem aprovação em `ALLOWED_MONITOR_HOSTS` e intervalo mínimo de 30 s.

Em Equipe e segurança, execute o cenário automático: saudável → degradado → indisponível → recuperado. Veja incidentes, notificações, timeline e histórico. A demo anônima é somente leitura, inclusive no servidor.

Rodada de 09/11, auditoria técnica: o rate limit atrás do proxy era um balde único global e foi corrigido; o login ganhou limite por conta; falhas internas do motor deixaram de abrir incidentes falsos; serviços alternando falha e lentidão passaram a ser detectados; a retenção acompanha a ingestão; convites funcionam para pessoas sem conta; foram adicionados abertura manual e reabertura de incidentes e exclusão de serviço; o SSE agora avisa só quando há mudança. Detalhes, o que foi executado e o que falta rodar estão em [docs/audit-2026-11-09.md](docs/audit-2026-11-09.md) e na [ADR 0007](docs/adr/0007-audit-hardening.md).

## Recursos implementados

- Serviços com ambiente, responsável, tags, criticidade, validação de HTTP/conteúdo, latência, timeout, SLO e runbook.
- Scheduler com 8 tarefas concorrentes, claims PostgreSQL, leases, descarte de resultados antigos e histórico único por execução. Falhas do próprio motor (capacidade, cancelamento no desligamento) devolvem o lease em vez de virar falha do serviço; o desligamento espera as checagens em andamento.
- Allowlist exata (ou modo opt-in de internet pública), validação de IPs/DNS, conexão fixada aos endereços aprovados, TLS padrão, sem redirects, limite de corpo e tempo. Exceção de simulador fixa e somente em profile demo não-prod.
- Dashboard com filtros consistentes, séries de latência média/p95, p50/p95 globais, cobertura estimada, lacunas e dados desatualizados. SSE com reconexão e fallback periódico.
- Incidente único por serviço; três checagens não saudáveis seguidas (falha ou lentidão, em qualquer combinação) abrem um incidente, e três falhas o tornam crítico. Inclui escalonamento, reconhecimento, responsável, comentários, recuperação após dois sucessos, reabertura se o serviço voltar a falhar em até 30 min, abertura manual e revisão pós-incidente.
- Janelas de manutenção e silenciamento com motivo, prazo e cancelamento. Manutenção preserva checagens e exclui amostras elegíveis do SLO.
- Central de notificações, certificado próximo do vencimento, lembretes, preferências, e-mail por outbox, deduplicação, retries e registro de entregas.
- SLO de checagens em sete dias, orçamento restante e alertas de consumo com múltiplas janelas e amostragem mínima. Não representa uptime contínuo nem uma SLA contratual.
- Recuperação/verificação por token com hash, expiração e uso único; convites vinculados ao e-mail, que também criam a conta de quem ainda não tem uma; troca de organização validada no servidor; papéis e proteção do último administrador.
- Login limitado por IP e por conta (10 falhas em 15 min, contando senha e TOTP); IP real do cliente atrás do nginx aceito apenas de proxies internos.
- MFA TOTP com segredo criptografado AES-GCM e códigos de recuperação de uso único; revogação por versão de sessão, inclusive após reset e mudança de papel.
- Página pública opcional com apenas nome/status dos serviços explicitamente selecionados.
- Micrometer, logs ECS/correlação, Prometheus autenticado por credencial de máquina e Grafana provisionado. Administrador de equipe não tem acesso à telemetria global.
- Agregação horária e retenção, scripts de backup/restauração isolada, pipeline CI e testes Java, PostgreSQL e navegador.

Veja [feature-matrix.md](docs/feature-matrix.md) para a situação de implementação, validação e limites de cada grupo. Resultados atuais estão em [validation-2026-11-04.md](docs/validation-2026-11-04.md), com histórico em [validation.md](docs/validation.md); arquivos de configuração presentes não equivalem a deploy realizado.

## Stack e arquitetura

Java 21, Spring Boot 4.1.2, Security, JPA/Hibernate para identidade, JDBC parametrizado para leases/analytics, PostgreSQL 17.11 no Compose/Testcontainers, Flyway e Springdoc 3.2.0. React 19, TypeScript 7, Vite 8, Tailwind 4, TanStack Query 5 e Router 7.

Monólito modular: `identity`, `monitoring`, `incidents`, `notifications`, `reporting`, `audit`, `shared` e adaptador `demo`. SSE invalida snapshots do tenant; dados de negócio não dependem da memória do stream. As séries são SVG interativo com seleção por teclado e tabela de apoio, sem biblioteca pesada de gráficos.

Jupiter 6 é gerenciado pelo BOM para compatibilidade com Spring Framework 7. Sem Redis, Kafka, Kubernetes ou microsserviços.

## Desenvolvimento sem containers da aplicação

Subir o banco com `docker compose up -d db`. Em um terminal Bash na raiz:

```bash
set -a
. ./.env
set +a
cd apps/api
./mvnw spring-boot:run
```

Em outro terminal: `cd apps/web`, `npm ci`, `npm run dev`. Abrir http://localhost:5173. API usa `DB_PASSWORD` obrigatório; Java fora do Compose não lê `.env` automaticamente. No PowerShell, definir `$env:DB_PASSWORD` e `$env:SPRING_PROFILES_ACTIVE="dev"`, depois `.\mvnw.cmd spring-boot:run`.

## Variáveis principais

| Variável | Função |
| --- | --- |
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | Conexão PostgreSQL; senha sem fallback |
| `SPRING_PROFILES_ACTIVE` | dev local; demo ativa o adaptador fixo; prod impede a exceção mesmo junto de demo |
| `ALLOWED_MONITOR_HOSTS` | Hosts autorizados, minúsculos, separados por vírgula, sem wildcard |
| `MONITOR_PUBLIC_INTERNET` | `false` por padrão. `true` aceita qualquer nome DNS público no cadastro; IPs resolvidos continuam tendo de ser públicos |
| `FORWARD_HEADERS_STRATEGY` | `none` por padrão. `native` (usado no Compose) aceita `X-Forwarded-For` só de proxies internos; não usar se a API estiver exposta diretamente |
| `DEMO_BASE_URL` | Endereço fixo configurado pelo operador; só ativo em demo não-prod |
| `ENGINE_ENABLED` | Ativa scheduler; nos testes determinísticos fica false |
| `MAIL_ENABLED` | Habilita entrega SMTP; sem configuração real fica false |
| `SMTP_HOST`, `SMTP_PORT`, `SMTP_USERNAME`, `SMTP_PASSWORD`, `SMTP_STARTTLS` | SMTP; prod exige STARTTLS |
| `MAIL_FROM`, `PUBLIC_BASE_URL` | Remetente e origem dos links; configurar HTTPS no domínio real |
| `OWLWATCH_MFA_KEY` ou `OWLWATCH_MFA_KEY_FILE` | 32 bytes Base64 para AES-GCM; preservar em backup protegido |
| `OWLWATCH_TELEMETRY_KEY` ou `OWLWATCH_TELEMETRY_KEY_FILE` | Credencial exclusiva de coleta, mínimo 32 caracteres |
| `REGISTRATION_ENABLED` | Cadastro self-service, desativado por padrão fora de dev |
| `OP_TEST_DB_URL`, `OP_TEST_DB_USERNAME`, `OP_TEST_DB_PASSWORD` | Alternativa explícita aos containers, exige banco `owlwatch_test` |

Reiniciar a API encerra sessões em memória. Os dados de monitoramento, incidentes e outbox continuam no banco. Não escalar horizontalmente a camada web sem revisar a estratégia de sessão.

## Testes

```bash
cd apps/api
./mvnw test
./mvnw verify
```

`verify` executa integração em PostgreSQL real via Testcontainers e exige Docker. Sem Docker, só usa banco externo se `OP_TEST_DB_URL` for explicitamente definido com nome `owlwatch_test`. Não pula integração silenciosamente.

```bash
cd apps/web
npm ci
npm run build
npm test
npx playwright install --with-deps chrome
npm run test:e2e
```

Para incluir o cenário operacional E2E: subir API com profile demo, simulador em 9090 e Mailpit SMTP 1025/API 8025; definir `OP_TEST_DEMO=true`. O teste só utiliza alvos e e-mails de laboratório. No Windows use `$env:OP_TEST_DEMO="true"`. Playwright inicia Vite; `OP_BROWSER_EXECUTABLE` permite um Chrome Headless Shell local.

## Documentação

- [Arquitetura e decisões](docs/architecture.md), [dados](docs/data-model.md), [ADRs](docs/adr/0001-modular-monolith.md), [auditoria de 09/11](docs/audit-2026-11-09.md).
- [API](docs/api.md), [segurança](docs/security.md), [testes](docs/testing.md), [evidências](docs/validation.md).
- [Demonstração](docs/demo.md), [operação](docs/operations.md), [roadmap](docs/roadmap.md).

Swagger é restrito a ADMIN e só habilitado em dev: `/swagger-ui/index.html`. Login/logout são filtros Spring Security e estão descritos no contrato HTTP.

## Publicação

Fontes e infraestrutura local preparados. Repositório GitHub, domínio, hospedagem, custo e acesso público dependem da indicação/aprovação de Gabriel. Nenhum push, deploy ou contratação é executado automaticamente. Os overlays de demonstração não são configuração de produção.
