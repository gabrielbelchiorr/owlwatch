# ADR 0001 · Monólito modular e PostgreSQL

Status: aceito para o MVP.

Contexto: um estudante precisa entregar uma operação demonstrável e explicar o sistema. A carga e a equipe não justificam operação distribuída.

Decisão: um processo Spring Boot organizado por domínio, um PostgreSQL e um front React. Schema por Flyway; Hibernate somente valida. Controllers recebem DTOs; transações vivem nos casos de uso. Não introduzir broker/cache externo.

Consequências: deploy e depuração simples, transações ACID e desenvolvimento local reproduzível. Um processo compartilha CPU e memória com o scheduler; concorrência limitada e timeouts serão indispensáveis. Escalabilidade horizontal só será permitida após leases e sessão compartilhada; sessões atuais em memória se perdem no restart.

Alternativas: microsserviços exigiriam comunicação, autenticação entre serviços, consistência e infraestrutura sem benefício medido. Modularização permite extrair um worker futuramente se métricas justificarem.
