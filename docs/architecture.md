# Arquitetura operacional

Monólito modular Java 21 / Spring Boot 4.1.4, React / TypeScript e PostgreSQL. A fundação de identidade usa JPA; leases, outbox e consultas analíticas usam JDBC parametrizado para expor explicitamente os locks e operações SQL necessárias. Todas as alterações de schema são Flyway.

```mermaid
flowchart TD
 B["React · mesma origem"] --> S["Spring Security · sessão, CSRF e tenant"]
 S --> I["Identity e audit"]
 S --> C["Services, incidents e reporting"]
 C --> D[("PostgreSQL")]
 I --> D
 D --> E["Scheduler · claims e leases"]
 E --> H["Cliente HTTP · DNS fixado e limites"]
 H --> R["Resultado e incidente em transação"]
 R --> D
 R --> O["Central e outbox"]
 O --> M["SMTP · canais de alerta"]
 P["Pipeline de CI · token"] --> G["Changes · deploys"]
 G --> D
 C --> V["SSE · snapshots e reconexão"]
 V --> B
```

## Invariantes

- Toda rota de recurso deriva a organização do principal. Cada requisição revalida membership, papel, estado do usuário e versão de sessão. Troca de organização exige membership e renova sessão/CSRF.
- O visitante da demo é VIEWER e tem todas as mutações de negócio/identidade bloqueadas no servidor. Administradores de equipes não acessam métricas globais; a coleta exige chave de máquina.
- Claim: SELECT FOR UPDATE SKIP LOCKED, até 8 serviços; gravar lease e próximo horário, commit; HTTP fora da transação; finalizar somente se token ainda coincide e lease não expirou.
- Configuração/pausa invalida o token do lease. Resposta antiga não muda estado nem incidente. Unique `(service_id,scheduled_at)` e lock por serviço protegem corrida de finalizações.
- Incidente tem índice parcial único por serviço enquanto ativo. Três falhas/degradações abrem; indisponibilidade escalona o mesmo incidente; dois sucessos recuperam e, entre o primeiro e o segundo, o serviço fica RECOVERING. ACK não altera serviço.
- A alteração do incidente e a criação de notificações/outbox pertencem à mesma transação. SMTP e canais rodam depois, com retries e chave de deduplicação; entrega é pelo menos uma vez.
- Manutenção mantém as checagens, marca amostras não elegíveis para SLO e suspende abertura/alertas. Silenciamento suspende notificações, não a detecção. Cancelamento é explícito e auditado.
- Sem amostra recente: UNKNOWN. Pausado: PAUSED. Nunca inferir sucesso durante ausência de coleta. Taxa de sucesso é calculada sobre amostras elegíveis, não uptime contínuo.
- SSE tem limite 3 por usuário, 20 por organização e 500 no processo. Revalida sessão/versão/papel, encerra em revogação e reconcilia por consultas. Nenhum dado crítico depende da entrega do stream.

## Módulos e estrutura

| Módulo/pasta | Responsabilidade |
| --- | --- |
| `identity` | Conta, membership, tokens, MFA e convites |
| `monitoring` | Políticas de destino, catálogo, claims, transporte e resultados |
| `incidents` | Ciclo de vida, regras e timeline |
| `changes` | Tokens de integração, deploys do CI e relação temporal com incidentes |
| `notifications` | Central, preferências, outbox, SMTP e canais (Discord, Slack, Google Chat, Telegram, ntfy) |
| `dependencies` | Catálogo e leitura das páginas de status de outras empresas |
| `reporting` | Dashboard, SLO, relatórios, retenção, SSE e página pública |
| `audit` | Registro de ações sensíveis por organização |
| `shared` | Configuração, persistência auxiliar, segurança e erros |
| `demo` | Adaptador de acesso read-only e controles do alvo fixo |
| `demo/simulator.py` | Servidor HTTP de laboratório, sem destinos externos |
| `infra/` | Prometheus, regras e Grafana provisionado |
| `scripts/` | Segredos de desenvolvimento, backup e restauração isolada |

Manter dependências simples entre módulos: monitoring → incidents → changes/notifications; reporting → changes; identity → notifications/audit. Controllers recebem DTOs e aplicam autorização; serviços de aplicação definem transações. Repositories/JDBC não são expostos como parâmetros de consulta ao cliente.

## Limites operacionais

100 serviços por organização, 50 membros, intervalo mínimo 30 s (5 s para alias de demo), timeout até 10 s e corpo até 32 KiB por checagem. Não há promessas de throughput sem benchmark do ambiente final. Sessões em memória exigem uma instância web; o banco preserva monitoramento e outbox após restart.

SLO de checagens é sete dias. Agregados horários são mantidos por 90 dias com histograma fixo; as consultas de p50/p95 da interface usam as amostras brutas de até sete dias. Cobertura é estimada e suas limitações são mostradas na interface.
