# ADR 0007 · Endurecimento após a auditoria de 09/11

Status: aceito e implementado. A validação desta rodada está em [audit-2026-11-09.md](../audit-2026-11-09.md), separando o que foi executado do que foi verificado só por leitura.

## 1. IP do cliente atrás do proxy

Contexto: no Compose, todo acesso de navegador passa pelo nginx, e a API via o IP do container web. O limite por IP virava um único balde global: 10 logins errados por minuto bloqueavam todos os usuários.

Decisão: usar o `RemoteIpValve` nativo do Tomcat (`server.forward-headers-strategy=native`, exposto como `FORWARD_HEADERS_STRATEGY`) em vez de código próprio. O nginx **sobrescreve** `X-Forwarded-For` com `$remote_addr`, então um valor enviado pelo cliente nunca é repassado. A valve só aceita o header quando o par TCP casa com a lista de proxies internos (padrão: redes privadas e loopback). O padrão da aplicação continua `none`. As propriedades `server.tomcat.remoteip.*-header` não são definidas, porque o Spring Boot ativaria a valve mesmo com `none`.

Consequência: a API não pode ficar alcançável por clientes não confiáveis numa rede privada. Em produção, publicar só o proxy e, se necessário, restringir `server.tomcat.remoteip.internal-proxies` ao endereço dele.

## 2. Limite de falhas por conta

Decisão: 10 falhas em 15 minutos por e-mail normalizado, contando senha e TOTP, com janela fixa (novas falhas não estendem o bloqueio) e memória limitada com evicção do mais antigo. A chave existe para qualquer e-mail, existente ou não. Atende ao ASVS V2.2.1 (até 100 falhas por hora por conta).

Trade-off aceito: um atacante consegue bloquear uma conta por 15 minutos. Alternativas como CAPTCHA ou atraso progressivo exigiriam dependência externa ou estado compartilhado. A recuperação de senha continua disponível.

## 3. Falha interna do motor não é falha do cliente

Decisão: `PROBE_CAPACITY` e `CANCELLED` (interrupção da thread) devolvem o lease (`CheckCoordinator.release`) e reagendam a checagem em até 5 s, sem gravar amostra, contar para incidente ou consumir SLO. No desligamento, o motor para de reivindicar, espera até 12 s pelas checagens em andamento (o timeout máximo é 10 s) e só então interrompe. `ConnectTimeoutException` herda de `InterruptedIOException`, mas é falha real do alvo, por isso a classificação usa o estado de interrupção da thread e não o tipo da exceção.

Métrica: `owlwatch_checks_total{outcome="INTERNAL_DISCARDED"}` com alerta, porque descartar demais significa perda de cobertura.

## 4. Detecção, flapping e incidentes manuais

- `degraded` passa a contar checagens consecutivas **não saudáveis** (lentas ou com falha). Antes, cada tipo zerava o contador do outro, e um serviço alternando timeout e lentidão nunca abria incidente.
- Uma edição que não muda o que a checagem mede (descrição, tags, runbook, SLO) não zera a sequência atual.
- Reabertura: uma nova falha até 30 minutos depois da recuperação automática, sem revisão registrada, reabre o mesmo incidente (`reopened_count`) em vez de abrir outro.
- Abertura manual (`source = MANUAL`) para problemas que a checagem não enxerga. Esses incidentes só são resolvidos por uma pessoa.

## 5. Monitoramento da internet pública (opt-in)

A ADR 0004 mantinha só a allowlist exata. Como SaaS, isso exige que o operador aprove cada host de cada cliente. Decisão: `MONITOR_PUBLIC_INTERNET=true` aceita qualquer nome DNS público no cadastro. As defesas que de fato impedem SSRF não mudam: todos os IPs resolvidos precisam ser públicos, a conexão é fixada neles, não há redirects e só portas padrão são aceitas. Nomes `localhost` e sufixos internos são recusados já no cadastro. Query string e percent-encoding continuam proibidos: costumam carregar tokens, e o endpoint aparece para todos os membros, inclusive VIEWER. O padrão continua desligado, e ligar o modo pressupõe egress filtrado na hospedagem e quotas por organização (100 serviços, intervalo mínimo de 30 s).

## 6. Tempo real orientado a mudanças

O SSE enviava `refresh` a cada 5 s para todos os clientes. Agora checagens, incidentes e catálogo publicam `OperationsChanged` dentro da transação, e o stream reage com `@TransactionalEventListener(AFTER_COMMIT)`, avisando só a organização afetada, no máximo a cada 3 s, com keep-alive a cada 15 s (abaixo dos 60 s de leitura do nginx). Limitação: o estado é por instância; com réplicas, usar `LISTEN/NOTIFY` do PostgreSQL.

## 7. Retenção que acompanha a ingestão

Um único `DELETE ... LIMIT 5000` por hora não acompanhava cerca de 12 mil checagens por hora. Agora a retenção apaga em lotes de 5 mil, cada um em sua própria transação, até 400 por execução, com índice em `checked_at` (V4). A consolidação horária cobre as últimas 26 horas e o backlog que será apagado, sem reprocessar 90 dias a cada execução.
