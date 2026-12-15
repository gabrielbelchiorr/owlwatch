# ADR 0004 · Destinos aprovados e execução limitada

Status: aceito e implementado no incremento operacional. Detalhes de transporte e limites no ADR 0005 e em security.md.

Decisão: o MVP só monitora endpoints previamente autorizados e presentes em allowlist exata. O cliente HTTP deverá conectar apenas a IPs aprovados pelo resolver, preservando hostname, SNI e verificação TLS. Validar uma URL e deixar o cliente resolver o DNS novamente não é suficiente.

Não seguir redirects. Negar redes privadas, loopback, link-local, multicast, endereços especiais e metadados cloud em IPv4/IPv6; aplicar a cada resolução/tentativa. Camada de egress bloqueia os mesmos destinos como defesa adicional. Simulador é um destino fixo em ambiente local isolado, controlado pelo servidor e sem opção de bypass no payload público.

Concorrência limitada, timeout total, tamanho de resposta limitado e lease com fencing token são requisitos antes de ativar o scheduler. Falha de uma checagem não derruba o lote. Um resultado para cada `(service_id, scheduled_at)`; HTTP fora da transação.

Consequências: limita flexibilidade e exige uma configuração de autorização, mas reduz o risco de transformar a demo em scanner/proxy. Permitir URLs públicas arbitrárias demandaria uma revisão maior de produto, abuso, quota e rede. Não declarar SSRF resolvido enquanto os testes de conexão, DNS e egress estiverem pendentes.

Fonte: https://cheatsheetseries.owasp.org/cheatsheets/Server_Side_Request_Forgery_Prevention_Cheat_Sheet.html

Atualização (09/11): o modo opt-in `MONITOR_PUBLIC_INTERNET` ([ADR 0007](0007-audit-hardening.md#5-monitoramento-da-internet-pública-opt-in)) relaxa somente a allowlist do cadastro; validação de IP após DNS, conexão fixada, portas padrão e ausência de redirects permanecem obrigatórias.
