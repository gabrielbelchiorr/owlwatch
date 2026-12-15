# Evidências do incremento operacional

Data: **02/11/2026**. Código executado localmente com contas e alvos de laboratório. Nenhum push, deploy, recurso pago ou acesso à GOATSKINS foi realizado.

## Suítes executadas

| Verificação | Resultado | Evidência/limite |
| --- | --- | --- |
| Java 21 / Spring Boot | Compilou e gerou JAR executável | Maven 3.9.12; API real iniciou e aplicou V1–V3 |
| Unitários Java | **48 passaram**, zero falhas/erros/ignorados | Política de conta, concorrência do limitador, 31 casos de destino, transporte HTTP e vetores TOTP |
| Integração PostgreSQL | **29 passaram**, zero falhas/erros/ignorados | PostgreSQL real 16.15: identidade, CSRF, tenant, MFA, outbox, claims/leases, incidentes, manutenção, filtros, percentil e retenção |
| Web | **7 passaram** | Vitest/Testing Library; cliente HTTP, acesso e regressão de logout |
| TypeScript / build Vite | **Passou** | JS ~361 kB bruto / ~110 kB gzip; CSS ~26 kB |
| E2E desktop/mobile | **6 passaram**, zero ignorados/flaky | API/banco/simulador/SMTP reais, sem mocks; Chrome Headless Shell 156 |
| Simulador Python | **3 passaram** | Cenário saudável/degradado/falha/recuperação, pico HTTP local limitado a 32 chamadas e rejeição de controle arbitrário |
| Npm audit | **0 alertas retornados** | Resultado pontual de dependências JS, não laudo de segurança |
| SBOM Java | **Gerado e validado** | CycloneDX 1.6, plugin 2.9.3, 127 componentes; inventário não equivale a análise CVE |

**93 testes aprovados:** 48 Java unitários + 29 integração + 7 web + 6 E2E + 3 do simulador. Totais extraídos dos XMLs JUnit e dos relatórios Vitest/Playwright, em [test-results.json](evidence/test-results.json). O resumo do navegador está em [e2e.json](evidence/e2e.json).

O cenário E2E cria uma organização, confirma o e-mail por mensagem recebida no Mailpit, cadastra o alvo fixo, observa UP, provoca falha, aguarda um único incidente, reconhece, recupera e observa a timeline. Também confirma e-mail de recuperação do serviço, conexão SSE e ausência de overflow mobile. No desktop, habilita MFA e autentica com código de recuperação. Parte da configuração usa a API; não é cobertura completa de todos os formulários por interface.

## Ensaios operacionais reais

| Ensaio | Resultado | Limite |
| --- | --- | --- |
| Readiness | UP com banco | HTTP local |
| Prometheus 3.15.1 | API coletada, `up{job="owlwatch"}=1`, gauge do scheduler presente | Binário nativo com mesmos jobs/regras e endereços locais; não execução da imagem Docker |
| Grafana 13.3.0 | Health/database OK, datasource provisionado e dashboard com oito painéis | Health e provisionamento verificados por HTTP; não revisão visual completa de cada painel |
| Configuração Prometheus | Config e quatro regras passaram no promtool | Regra válida não prova entrega de alerta de infraestrutura a destino externo |
| Compose | Base e combinação demo/observabilidade passaram no `config --quiet` | CLI standalone 5.6.1; sem daemon/build de imagens |
| Backup/restauração | pg_dump custom + pg_restore em banco isolado concluídos | 3 migrações, 175 checagens e 13 incidentes restaurados; origem continuou recebendo checks após snapshot |
| Carga curta | 200/200 leituras válidas, 20 workers, zero erros | 1,893 s, p95 cliente 503,18 ms; sandbox compartilhado, sem aquecimento/hardware controlado; **não é benchmark de capacidade** |
| Formatação e scripts | Prettier/check web; formatter Java; sintaxe Python/shell | Formatação não substitui revisão de código |

Evidências: [operations-smoke.json](evidence/operations-smoke.json), [backup-restore.json](evidence/backup-restore.json), [load-smoke.json](evidence/load-smoke.json), [SBOM Java](evidence/api-sbom.json). Não há dumps, credenciais, cookies nem dados reais nesses arquivos.

## Correções relevantes durante a validação

- AuthenticationManager ficou restrito ao provider que valida MFA, eliminando fallback de autenticação sem segundo fator.
- Guards de sessão/tenant passaram a validar membership e epoch persistidos; visitante da demo não pode revogar a identidade compartilhada.
- Pausa/edição invalidam leases; finalização antiga e corrida na abertura não geram resultados/incidentes duplicados.
- Cancelamento de manutenção ganhou `cancelled_at`, sem depender de alterar o período original.
- Filtros do dashboard passaram a limitar também agregados, séries e incidentes ao mesmo conjunto de serviços.
- A retenção consolida backlog antes de removê-lo, corta horas completas e não reduz agregados já consolidados. Teste de regressão executado.
- Indicador SSE voltou a aparecer no celular; correção confirmada pela repetição dos seis E2E.
- Falha inicial do binário Prometheus foi causada por extração local incompleta. Nova extração permitiu validar a coleta real; nenhuma mudança no produto foi necessária.

## Ambiente e adaptações

JDK Temurin **21.0.13**, Maven **3.9.12**, Node **24.22.1**, npm **11.9.0**, PostgreSQL **16.15 nativo**, Google Chrome Headless Shell **156.0.8078.4**, Mailpit **1.33.0**. Ferramentas/binários de validação não fazem parte dos fontes.

Sem daemon Docker neste ambiente. O banco isolado iniciou somente em TCP localhost com adaptação temporária de UID no bootstrap, exigida pelo sandbox que executa como root; SQL/engine não foram substituídos. O adaptador não é entregue nem usado em produção. O projeto oficial continua configurado com **PostgreSQL 17.11 / Testcontainers**. Essa diferença permanece explícita.

Chrome completo é bloqueado pelas restrições de sockets Unix; os testes usaram Headless Shell oficial por `OP_BROWSER_EXECUTABLE`. Não alegar que a instalação do Chrome completo foi validada aqui.

## Validações pendentes

- Build/execução de imagens Docker, redes/secrets dos overlays e Testcontainers com PostgreSQL 17.11.
- Execução remota dos quatro jobs CI; fontes preparados, sem repositório escolhido ou push.
- SMTP real/entregabilidade, HTTPS/cookie Secure/HSTS no domínio final, ingress confiável e firewall de egress.
- Revisão independente SSRF/TLS/DNS em rede real, análise CVE Java/imagens/licenças e pentest. Testes locais não certificam resistência a todos os ataques.
- Carga sustentada/saturação, queda de banco/rede durante commits, failover, restauração em hospedagem e monitor externo.
- Auditoria completa de acessibilidade com teclado/leitor de tela; testes atuais incluem labels, navegação e dimensões desktop/mobile.
- Vídeo gravado, publicação pública, domínio, hospedagem e política de acesso/custos.

Para executar localmente, seguir o README e docs/demo.md.
