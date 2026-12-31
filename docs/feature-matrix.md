# Matriz de recursos · incremento operacional

Os recursos abaixo foram implementados no código. A execução dos testes fica registrada no CI; dependências externas e limites continuam explícitos.

| Grupo | Entregue | Limite importante |
| --- | --- | --- |
| Monitoramento | HTTP/HTTPS, porta TCP, DNS e heartbeat; conteúdo presente ou ausente, latência por etapa, certificado, domínio, pausa, verificação sob demanda | Só destinos públicos, sem headers arbitrários nem credenciais de terceiros; sem ICMP e de uma única região |
| Verificação avulsa | Qualquer endereço permitido, sem cadastro, com tempos, resposta e vencimentos | Sai do servidor do Owlwatch; 20/min por usuário |
| Queda da própria internet | Falhas de rede são descartadas enquanto o servidor está sem conexão | Só atua se 1.1.1.1 ou 8.8.8.8 já responderam antes |
| SSRF | URI estrita, allowlist, bloqueio IPv4/IPv6 especiais, DNS fixado no transporte e redirects desativados | Política conservadora; firewall de egress da hospedagem e revisão independente antes de publicação |
| Concorrência | Claim SKIP LOCKED, lease com token, limite 8, execução única e descarte após edição/pausa | Uma instância de sessão no MVP; lease não cancela instantaneamente um socket antigo |
| Dashboard | Filtros, p50/p95, séries com gaps, tabela acessível, cobertura estimada, stale/overdue | Cobertura é estimativa; alterações de intervalo/pausas afetam o denominador |
| Tempo real | SSE por usuário/organização, limite de conexões, heartbeat/snapshot e fallback periódico | Reconcilia por consultas; não mantém um broker de eventos históricos |
| Incidentes | Abertura, escalonamento, ACK, responsável, comentários, resolução e postmortem | Responsáveis precisam ser ADMIN/OPERATOR do mesmo tenant; resolver um automático exige recuperação recente ou serviço pausado |
| Alertas | Deduplicação, lembrete horário, recuperação, certificado, preferências e central | Alertas de SLO só disparam com amostragem/cobertura mínima |
| Discord, Slack, Google Chat, Telegram e ntfy | Canais por organização, URL cifrada, severidade mínima, teste, retries e `Retry-After` | Entrega pelo menos uma vez; sem webhook genérico nem escala de plantão |
| Deploys do CI | Token revogável, deduplicação, marcação no gráfico, lista no incidente e taxa de 30 dias | Relação temporal de 60 min; é pista, não causa comprovada |
| E-mail | Outbox persistente, claim, backoff, cinco tentativas, registro e limpeza de conteúdo enviado | Entrega pelo menos uma vez; crash após SMTP pode duplicar, não há promessa exactly-once |
| Manutenção | Janelas de até 7 dias, motivo, cancelamento e exclusão do SLO | Uma manutenção não apaga amostras nem histórico de incidentes |
| SLO | Meta de 7 dias sobre checagens, orçamento e burn rate 1h/5m + 6h/30m | Não mede experiência de todos os usuários, múltiplas regiões ou uptime contínuo |
| Identidade | Recuperação, verificação, convite, troca de organização e revogação | Requer SMTP configurado; resposta uniforme não comprova resistência temporal sob todas as cargas |
| MFA | TOTP, AES-GCM, prevenção de replay, dez códigos de recuperação | Necessita chave persistente; configuração manual do autenticador, sem SMS |
| Demo | Serviço isolado 500/latência/timeout/intermitência/cenário/pico local e visitante read-only | Não existe ação de caos contra destino fornecido pelo visitante; demo não funciona em prod |
| Página pública | Opt-in por serviço e por página; estado, 90 dias, incidentes, manutenções, avisos, RSS e selo | Sem causas, endpoints, e-mails ou runbooks; em localhost só abre neste computador |
| Relatórios | Disponibilidade, incidentes e quedas em 7/30/90 dias, comparação e impressão; resumo semanal | Lentidão conta como no ar; sem comparação em 90 dias |
| Dependências | Página oficial de status de 31 empresas, aviso na mudança e pista no incidente | Catálogo fixo; depende do que cada empresa publica |
| Uso diário | Busca rápida (Ctrl K), aviso do navegador, título da aba e instalação como app | Aviso do navegador exige uma aba aberta |
| Telemetria | Prometheus com credencial de máquina, Grafana provisionado, scheduler/HTTP/JVM/JDBC/mail | Alerta do Prometheus não entrega e-mail sem roteador externo; regras e visualização existem |
| Retenção | Resultados brutos 7 dias, agregados horários 90 dias e notificações 90 dias | Limpeza bruta em lotes; p95 global nunca é média de p95 de buckets |
| Backups | Scripts dump/restauração em banco com sufixo protegido | Automação da hospedagem e cópia externa protegida dependem da operação de produção |
| CI e release | Java/PostgreSQL, TS/web, E2E, Compose/build de imagens e audit npm | Quatro jobs no GitHub Actions a cada push; não há deploy automático |

Fora do escopo desta versão: redes internas arbitrárias, monitoramento autenticado com segredos do cliente, múltiplas regiões, faturamento, escalas de plantão, webhooks públicos arbitrários, SMS, IA de diagnóstico e orquestração distribuída. Adicionar esses recursos exigiria novos requisitos e revisão de risco/custo.


## Incrementos de 04/11

| Recurso | Implementação | Verificação/limite |
| --- | --- | --- |
| CSV | Snapshot no servidor, tenant, período/estado, UTF-8 e proteção de fórmulas | Integração PostgreSQL e download E2E; até 10 mil linhas com aviso |
| Relatório | Revisão estruturada, duração, resolução, timeline, TXT e impressão/PDF | Fluxos E2E e preview visual; revisar conteúdo interno antes de compartilhar |
| Demonstração guiada | Etapas por dados reais; controle ADMIN do alvo fixo | Cenário completo em desktop/mobile; não ignora manutenção nem inventa eventos |
| Acessibilidade | Foco de SPA/formulário, menu mobile, regiões/tabelas e gráfico | Axe e teclado passaram nos estados testados; leitor de tela/iOS reais pendentes |
| Recuperação operacional | API abruptamente encerrada, lease, outbox e banco interrompido | Roteiro passou nativamente no PostgreSQL 17.11; Docker/CI preparados |


## Incrementos de 09/11 (auditoria)

| Recurso | Implementação | Verificação/limite |
| --- | --- | --- |
| Rate limit atrás do proxy | RemoteIpValve nativo + nginx sobrescrevendo XFF | IT com servidor real (`ForwardedClientAddressIT`) |
| Limite por conta | 10 falhas/15 min, senha e TOTP | Unit + IT; bloqueio de 15 min é um trade-off aceito |
| Falso positivo interno | Release do lease para PROBE_CAPACITY/CANCELLED; desligamento gracioso | Unit (Mockito) + IT; métrica e alerta INTERNAL_DISCARDED |
| Detecção alternada | `degraded` = não saudáveis consecutivos | IT `ReliabilityIT` |
| Incidentes | Manual, reabertura em até 30 min, nomes na timeline | IT; SQL validado em PostgreSQL 16 local |
| Exclusão de serviço | ADMIN, transacional, auditoria preservada | IT + teste de componente |
| Convite sem conta e verificação pelo link | `/access/invite`, `/access/verify` | IT + testes de componente |
| Retenção | Lotes de 5 mil em transações curtas, índice `checked_at` (V4) | 30 mil linhas removidas em 6 lotes no PostgreSQL local; IT com 10.123 linhas |
| SSE | Aviso após commit, só para a organização afetada, keep-alive | IT `eventStreamNotifiesOnlyTheOrganizationThatChanged` (isolamento por organização) |
| Internet pública | Opt-in `MONITOR_PUBLIC_INTERNET` | Unit; exige egress filtrado antes de ativar em produção |
