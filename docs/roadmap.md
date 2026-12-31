# Roadmap e critérios de conclusão

Os módulos operacionais estão implementados; os critérios que dependem da infraestrutura final continuam separados.

| Fase | Incremento implementado | Critério objetivo | Pendência |
| --- | --- | --- | --- |
| 1 · Fundação | Identidade, PostgreSQL, React, Flyway, Compose e CI | Ambiente novo aplica migrações; readiness UP; cadastro/login/logout e CSRF passam | Concluído: ambiente completo em Docker local e no CI |
| 2 · Monitoramento | Catálogo, SSRF, transporte fixado, motor, leases, histórico e simulador | Claims/finalizações concorrentes sem duplicatas; timeout/corpo limitados; destinos proibidos negados | Repetir matriz de rede/TLS no ambiente final |
| 3 · Dashboard | Métricas, filtros, séries, estados, detalhe e SSE/fallback | Filtros afetam contagens/séries; p95 conhecido correto; SSE conecta; mobile não expande a página | Acessibilidade ampliada e medição no hardware final |
| 4 · Incidentes | Ciclo de vida, runbooks, timeline, revisão, central/outbox e janelas | 3 falhas abrem um incidente; ACK preserva falha; 2 sucessos resolvem; alerta chega ao SMTP local | SMTP real e entregabilidade somente após autorização |
| 5 · Qualidade e operação | MFA, recuperação, convites, revogação, testes, Prometheus/Grafana, retenção e backup | Regressões aprovadas; MFA sem bypass; coleta UP; dez painéis provisionados; dump restaurado | Segurança independente, carga sustentada e operação cloud |
| 6 · Portfólio | Cenário reproduzível, demonstração guiada, roteiro e página pública opt-in | Recrutador acessa demo read-only; repo reproduzível; vídeo demonstra evidência e limites | Aprovar hosting/custo, publicar e gravar |

A matriz por recurso está em [feature-matrix.md](feature-matrix.md); resultados dos testes, nas [execuções do CI](https://github.com/gabrielbelchiorr/owlwatch/actions/workflows/ci.yml). Implementação local não significa publicação nem auditoria de produção.

## Próximas tarefas priorizadas

1. **Concluído:** Compose/build das imagens, Testcontainers com PostgreSQL 17.11, E2E e ensaio de queda rodam no GitHub Actions a cada push.
2. **Concluído:** repositório publicado em github.com/gabrielbelchiorr/owlwatch, com os quatro jobs de CI verdes.
3. **Concluído (29/12):** alertas no Discord e no Slack e deploys do CI ligados aos incidentes ([ADR 0008](adr/0008-channels-and-changes.md)).
4. **P0 antes de publicação:** aprovar custo/hosting, configurar HTTPS/SMTP/egress/ingress, separar usuário de migração/runtime e proteger backups/chave MFA.
5. **P1:** repetir SSRF/TLS/DNS e segurança na infraestrutura escolhida; medir carga sustentada e falha de banco/rede; configurar monitor externo e roteamento de alertas da infraestrutura.
6. **P1:** executar auditoria de acessibilidade e ampliar testes dos formulários operacionais conforme mudanças de produto.
7. **P1:** sessão e limites de acesso compartilhados no banco, para não deslogar todos a cada reinício e permitir mais de uma instância.
8. **Concluído (31/12):** portas, DNS, tarefas agendadas por sinal de vida, vencimento de domínio, tempos por etapa e verificação avulsa ([ADR 0009](adr/0009-monitor-types.md)).
9. **Concluído (31/12):** alertas no celular e no Telegram, relatórios, página pública com 90 dias e dependências externas ([ADR 0010](adr/0010-communication-and-dependencies.md)).
10. **P2:** publicar demo controlada, gravar roteiro de três minutos e revisar texto de portfólio com resultados reais.

Ficam para demanda futura: múltiplas regiões, escalas de plantão, monitoramento autenticado de terceiros, webhooks arbitrários, faturamento e operação distribuída. Cada um exige requisitos e revisão de custo/risco próprios.
