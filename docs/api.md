# API · incremento operacional

Base `/api/v1`. Sessão HttpOnly com cookie `OWLWATCH_SESSION`, mesma origem e CSRF nas mutações. Primeiro obter `GET /auth/csrf`; enviar `X-CSRF-TOKEN`; renovar após login, logout, troca de organização e confirmação de MFA. Login é form URL-encoded (`email`, `password`, `code` opcional para MFA); demais entradas são JSON.

| Rotas | Permissão e comportamento |
| --- | --- |
| `GET /auth/csrf`, `POST /auth/register`, `POST /auth/login`, `POST /auth/logout`, `GET /auth/me` | Fluxos da fundação; cadastro cria organização própria e ADMIN; `me` inclui `readOnly`. Login: 429 após 10 falhas/15 min na mesma conta |
| `POST /access/recovery` | Público + CSRF + rate limit; resposta uniforme 202 |
| `POST /access/reset` | Público + CSRF; `{token,password}`, uso único e revogação |
| `POST /access/verify` | Público + CSRF; `{token}`; confirma o e-mail sem sessão (token vinculado ao usuário) |
| `POST /access/invite/preview` | Público + CSRF; `{token}` → organização, papel, e-mail e se já existe conta |
| `POST /access/invite` | Público + CSRF; `{token,displayName,password}`; cria a conta com o e-mail do token (201) |
| `GET /account`, `POST /account/verification`, `POST /account/verify` | Conta autenticada; confirmação por `{token}` |
| `GET /account/organizations`, `POST /account/organizations/{id}/switch` | Membership obrigatória; sessão e CSRF renovados |
| `GET /account/team` | Lista de membros da organização atual |
| `POST /account/invites`, `PUT /account/team/{id}` | ADMIN; convite `{email,role}`, alteração `{role,remove}`; protege último ADMIN |
| `POST /account/accept-invite` | Autenticado, token e e-mail da conta precisam coincidir |
| `POST /account/revoke-sessions` | Revoga todas as sessões do usuário |
| `POST /account/mfa/begin` | `{password}`; entrega segredo/otpauth para configuração manual |
| `POST /account/mfa/confirm` | `{code}`; ativa MFA e entrega dez códigos uma vez |
| `POST /account/mfa/disable` | `{password,code}`; desativa e revoga sessões |
| `GET /services`, `GET /services/{id}` | Todos os papéis; listagem até 100 com filtros environment/status |
| `POST /services`, `PUT /services/{id}` | ADMIN/OPERATOR; payload do catálogo |
| `POST /services/{id}/enabled` | ADMIN/OPERATOR; `{enabled}`; invalida lease |
| `DELETE /services/{id}` | ADMIN; 204; remove checagens, incidentes, janelas e anotações; mantém a auditoria |
| `POST /services/{id}/check` | ADMIN/OPERATOR; antecipa a próxima checagem (202); não se aplica a heartbeat |
| `GET /services/{id}/heartbeat` | ADMIN/OPERATOR; token do endereço de sinal |
| `GET\|POST /ping/{token}`, `/ping/{token}/fail` | Público, sem CSRF; sinal de sucesso ou de falha da tarefa; 30/min por token |
| `POST /tools/check` | Autenticado; verificação avulsa `{target,expectedStatus,expectedContent,contentMode}`; nada é gravado; 20/min por usuário |
| `GET /tools/domain?host=` | Autenticado; vencimento do domínio por RDAP; 404 se a extensão não publicar |
| `GET /services/pulse` | Últimas 32 checagens de cada serviço (até 24 h), da mais antiga à mais nova |
| `GET /services/{id}/checks?hours=24&page=0` | Até 100 resultados por página, período 1–168 h |
| `GET/POST /services/{id}/windows`, `DELETE /services/{id}/windows/{window}` | Consulta ou agendamento/cancelamento, escrita ADMIN/OPERATOR |
| `GET/POST /services/{id}/annotations` | Consulta ou anotação `{kind,message}`; escrita ADMIN/OPERATOR |
| `GET /reporting/dashboard?hours=24&environment=&status=` | Snapshot com serviços, métricas, gráficos, timeline, SLO operacional e atrasos |
| `GET /reporting/services/{id}?hours=24`, `GET /reporting/services/{id}/hourly` | Relatório, SLO e agregados horários até 90 dias |
| `GET /reporting/services/{id}/availability?days=30` | Disponibilidade diária (UTC) de 30 ou 90 dias a partir dos agregados horários: total, saudáveis, taxa e série por dia |
| `GET /events` | SSE autenticado; evento `refresh` só quando algo mudou na organização (após o commit, no máximo a cada 3 s) e comentário keep-alive a cada 15 s; refazer consultas ao reconectar |
| `GET /incidents?status=&page=0`, `GET /incidents/{id}` | Histórico, timeline e runbook |
| `POST /incidents` | ADMIN/OPERATOR; abertura manual `{serviceId,severity,title,message}`; 400 se já houver incidente ativo |
| `POST /incidents/{id}/actions` | ADMIN/OPERATOR; `{action,message,assigneeId}` |
| `GET /notifications`, `POST /notifications/{id}/read` | Somente notificações do próprio usuário e tenant |
| `GET/PUT /notifications/preferences` | `{emailEnabled,minimumSeverity,weeklySummary}`; e-mail exige endereço confirmado |
| `GET /notifications/deliveries` | ADMIN; estado e tentativas, sem corpo/token de e-mail |
| `POST /notifications/read-all` | Marca como lidas todas as notificações do próprio usuário no tenant |
| `GET/POST /notifications/channels` | ADMIN; `{kind:DISCORD\|SLACK\|GOOGLE_CHAT\|TELEGRAM\|NTFY,name,url,minimumSeverity}`; até 5; a URL nunca volta na resposta |
| `POST /notifications/channels/{id}/test`, `DELETE /notifications/channels/{id}` | ADMIN; teste passa pela outbox (202); excluir remove as entregas pendentes |
| `GET/POST /integrations/tokens`, `DELETE /integrations/tokens/{id}` | ADMIN; até 10 ativos; valor exibido só na criação |
| `POST /ingest/deployments` | Bearer `owl_…`, sem sessão nem CSRF; `{serviceId,version,description}`; 201, ou 200 com `duplicate:true` se a versão se repetir em 10 min; 60/min por token |
| `GET/PUT /status-page` | ADMIN; `{slug,title,enabled}` |
| `GET/POST /status-page/posts`, `DELETE /status-page/posts/{id}` | ADMIN; avisos `{title,message}` exibidos na página pública |
| `GET /public/status/{slug}` | Público; nomes, estados, 90 dias, incidentes, manutenções e avisos dos serviços opt-in |
| `GET /public/status/{slug}/feed.xml`, `GET /public/status/{slug}/badge.svg` | Público; RSS e selo com o estado geral |
| `GET /reporting/uptime?days=30` | 7, 30 ou 90 dias; disponibilidade, incidentes e quedas por serviço |
| `GET /dependencies` | Catálogo e estado das acompanhadas |
| `PUT/DELETE /dependencies/{provider}` | ADMIN/OPERATOR; acompanha ou deixa de acompanhar uma empresa do catálogo |
| `GET /public/config` | Público; informa se demo está habilitada |
| `POST /demo/access` | Público + CSRF/rate limit; VIEWER fixo somente leitura, fora de prod |
| `POST /demo/scenario` | ADMIN, somente demo; `{mode}` de catálogo fixo |
| `GET /audit?page=0&size=20` | ADMIN do tenant; paginação até 100 |

Catálogo de serviço: `name`, `description`, `endpoint`, `environment` (PRODUCTION/STAGING/DEVELOPMENT), `ownerName`, `tags`, `criticality` (LOW/MEDIUM/HIGH), `intervalSeconds`, `timeoutMs`, `latencyThresholdMs`, `expectedStatus`, `expectedContent`, `runbook`, `sloTarget`, `enabled`, `publicVisible` e, opcionais, `contentMode` (CONTAINS/ABSENT), `failureThreshold` (1–10, padrão 3) e `graceSeconds` (só heartbeat, padrão 300).

`endpoint` define o tipo do monitor: `http(s)://…`, `tcp://host:porta`, `dns://host/TIPO` (A, AAAA, CNAME, MX, NS, TXT) ou `heartbeat`. As checagens trazem `dnsMs`, `connectMs`, `tlsMs` e `firstByteMs`; o incidente traz `evidence`.

Ações de incidente: ACKNOWLEDGE, ASSIGN, COMMENT, RESOLVE, POSTMORTEM. Incidentes têm `source` (AUTOMATIC/MANUAL) e `reopenedCount`. Os manuais não são resolvidos por checagens saudáveis. Os automáticos reabrem se o serviço voltar a falhar até 30 minutos depois da recuperação e ainda não houver revisão. O detalhe inclui `assignedName` e `actorName` em cada evento. Janela: `{kind:MAINTENANCE|SILENCE,startsAt,endsAt,reason}` com timestamps ISO-8601. Anotações: DEPLOY, CHANGE, NOTE.

RESOLVE exige o texto da resolução. Incidentes automáticos de um serviço ativo também exigem uma checagem saudável recente; os manuais e os de serviços pausados, não. O detalhe do incidente traz `recentChanges` (DEPLOY e CHANGE da hora anterior à abertura), e o relatório do serviço traz `deployments` (30 dias: total, seguidos de incidente automático em até 60 min e taxa). É proximidade no tempo, não prova de causa.

`/actuator/health`, `/liveness` e `/readiness` são públicos e sem detalhes. `/actuator/prometheus` exige `Authorization: Bearer <credencial de máquina>`; cookie de ADMIN não dá esse acesso. Swagger/OpenAPI só em dev e ADMIN. Documentação de controllers é gerada; endpoints de login/logout do filtro seguem o contrato acima.

Erros Problem Details: 400 validação/política (`detail` explica a regra violada); 401 autenticação/sessão revogada; 403 CSRF/permissão/read-only; 404 recurso não visível; 409 conflito; 413 corpo acima de 16 KiB; 429 limite, com Retry-After. Não refletir senha, hash, SQL ou stack trace. Correlacionar pelo header `X-Correlation-ID`.


## Exportações autenticadas

- `GET /api/v1/exports/services/{id}/checks.csv?hours=24`: checagens do serviço acessível, período 1–168 horas.
- `GET /api/v1/exports/incidents.csv?hours=168&status=OPEN`: resumo de incidentes abertos no período, filtro opcional OPEN/ACKNOWLEDGED/RESOLVED.

ADMIN, OPERATOR e VIEWER podem exportar recursos do próprio tenant; conta anônima recebe 401 e recurso estrangeiro 404. Não existe parâmetro organizationId que amplie acesso. Resultados em uma única consulta, ordenados do mais recente ao mais antigo, com limite de 10.000 linhas e corte temporal no servidor. Um resultado com truncamento não representa o histórico completo.

CSV UTF-8 com BOM, vírgula, aspas RFC 4180 e datas UTC. Headers: Content-Disposition attachment, Cache-Control no-store, X-Export-Limit, X-Export-Truncated e X-Export-Generated-At. A interface avisa quando o limite exige reduzir o período. Textos que poderiam iniciar fórmulas de planilha são neutralizados com apóstrofo.

Relatório individual usa `GET /api/v1/incidents/{id}` e revisão estruturada usa a ação POSTMORTEM existente. A rota web `/incidents/{id}/report` mantém autenticação e autorização; não é uma página pública. `/demo-guide` usa somente o adaptador demo existente e exige ADMIN para controlar o cenário.
