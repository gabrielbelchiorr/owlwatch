# Modelo de dados atual

Schema versionado em V1 (identidade/auditoria), V2 (operações e identidade avançada), V3 (cancelamento de janelas), V4 (índices de retenção/histórico, semântica dos contadores, origem e reaberturas de incidentes), V5 (canais de alerta, tokens de integração, versão do deploy e link das notificações), V6 (tipos de monitor, confirmação configurável, tempos por etapa, evidência e vencimento do domínio) e V7 (novos canais, avisos públicos, resumo semanal e dependências). Hibernate valida as entidades JPA; novas operações usam JDBC parametrizado sobre o mesmo PostgreSQL e gerenciador transacional.

```mermaid
erDiagram
 ORGANIZATIONS ||--o{ MEMBERSHIPS : contains
 APP_USERS ||--o{ MEMBERSHIPS : participates
 ORGANIZATIONS ||--o{ MONITORED_SERVICES : owns
 MONITORED_SERVICES ||--o{ CHECK_RESULTS : records
 MONITORED_SERVICES ||--o{ INCIDENTS : experiences
 INCIDENTS ||--o{ INCIDENT_EVENTS : tracks
 MONITORED_SERVICES ||--o{ SERVICE_WINDOWS : schedules
 MONITORED_SERVICES ||--o{ SERVICE_ANNOTATIONS : annotates
 MONITORED_SERVICES ||--o{ HOURLY_METRICS : aggregates
 APP_USERS ||--o{ NOTIFICATIONS : receives
 APP_USERS ||--o{ IDENTITY_TOKENS : owns
 APP_USERS ||--o{ MFA_RECOVERY_CODES : recovers
 ORGANIZATIONS ||--o{ MAIL_OUTBOX : queues
 ORGANIZATIONS ||--o{ ALERT_CHANNELS : alerts
 ALERT_CHANNELS ||--o{ CHANNEL_OUTBOX : queues
 ORGANIZATIONS ||--o{ INTEGRATION_TOKENS : authorizes
 ORGANIZATIONS ||--o{ AUDIT_EVENTS : records
 ORGANIZATIONS ||--o| PUBLIC_PAGES : publishes
```

| Tabela | Invariantes |
| --- | --- |
| `app_users` | E-mail normalizado UNIQUE, hash BCrypt, confirmação, versão de sessão e segredo MFA cifrado |
| `memberships` | Unique `(organization_id,user_id)`; papéis limitados; mudança validada no servidor |
| `monitored_services` | Configuração, estado, contadores, agendamento e lease token; unique `(organization_id,id)`. `failures` = FAILED consecutivos; `degraded` = não saudáveis consecutivos (DEGRADED ou FAILED); `successes` = HEALTHY consecutivos. `heartbeat_token` único; `domain_*` atualizado uma vez por dia |
| `check_results` | Unique `(service_id,scheduled_at)`; FK composta tenant/serviço; outcome, erro sanitizado, latência nullable, tempos por etapa e elegibilidade SLO; índice em `checked_at` para a retenção em lotes (V4) |
| `incidents` | Índice parcial único de incidente ativo por serviço; FK composta; datas de ACK/resolução; `source` AUTOMATIC/MANUAL e `reopened_count` (V4); `evidence` com a resposta observada (V6) |
| `incident_events` | Timeline de ator/tipo/mensagem; FK composta com incidente |
| `service_windows` | MAINTENANCE/SILENCE, datas, motivo e `cancelled_at`; duração limitada pela aplicação |
| `service_annotations` | Deploy/change/note com timestamp, ator (nulo quando veio do CI) e `version` |
| `notifications` | Unique `(user_id,event_key)`; tenant e recipient obrigatórios |
| `notification_preferences` | Por tenant/usuário; e-mail exige confirmação |
| `mail_outbox` | Chave de entrega única, claim/lease, tentativas, backoff e estado |
| `alert_channels` | Discord, Slack, Google Chat, Telegram e ntfy por tenant; URL cifrada com AES-GCM; severidade mínima |
| `status_posts` | Avisos da página pública por tenant (V7) |
| `dependency_watches`, `provider_status` | Empresas acompanhadas por tenant e o último estado lido, compartilhado entre tenants (V7) |
| `channel_outbox` | Mesmo padrão da `mail_outbox`; chave `canal:evento` única; apagada junto com o canal |
| `integration_tokens` | Somente o hash SHA-256; último uso e revogação |
| `identity_tokens` | Somente hash do token; propósito, e-mail/role quando convite, expiração e used_at |
| `mfa_recovery_codes` | Hash por usuário e uso único |
| `hourly_metrics` | Unique `(service_id,hour)`; contagens e histograma, sem média de p95 |
| `public_pages` | Slug único; publicação explicitamente habilitada |
| `audit_events` | Tenant, ator, ação, recurso e timestamp; índice de leitura paginada |

Resultados brutos e comentários nunca aceitam organização do cliente como fonte de autoridade. Datas usam TIMESTAMPTZ e Instant. Comentários/runbooks são texto, sem HTML renderizado. Índices de schedule, histórico, outbox e incidentes são definidos nas migrações.

O modelo permite várias memberships; a troca de organização é uma ação explícita que verifica o vínculo e renova sessão/CSRF. O banco de desenvolvimento usa o proprietário para facilitar bootstrap; produção deve separar usuários de migração/runtime e restringir privilégios.

## Crescimento e retenção

Cada serviço gera `3600 / intervalo` checagens por hora: 100 serviços a cada 30 s geram cerca de 12 mil por hora e 2 milhões em 7 dias. A retenção roda de hora em hora e consolida em `hourly_metrics` as últimas 26 horas completas, mais todo o backlog anterior ao corte de 7 dias. Depois remove esse backlog em lotes de 5 mil linhas, cada lote na sua própria transação, até 400 lotes (2 milhões de linhas) por execução, e registra `retention_backlog_remaining` se sobrar. Até V3, um único lote de 5 mil por hora não acompanhava essa taxa e a tabela crescia sem limite. Excluir um serviço remove o histórico dele na mesma transação, na ordem inversa das chaves estrangeiras. A auditoria é preservada.
