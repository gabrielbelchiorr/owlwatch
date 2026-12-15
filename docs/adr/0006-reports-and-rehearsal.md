# ADR 0006 · Exportação, revisão e ensaio de recuperação

Status: implementado; evidências da rodada em validation-2026-11-04.md.

## Exportações

CSV é gerado no servidor em uma consulta limitada e filtrada pelo tenant do principal, período e recurso. Isso evita percorrer páginas com inserções concorrentes e misturar snapshots. Limite de 10 mil linhas, busca de uma linha adicional para detectar truncamento, timestamp de corte no servidor e aviso explícito ao cliente. Contas VIEWER podem exportar os mesmos recursos que podem ler.

UTF-8 com BOM, vírgula, CRLF, aspas escapadas e datas ISO UTC. Texto que pode iniciar fórmula de planilha recebe apóstrofo; números preservam seu tipo. Resposta é attachment e no-store. CSV de incidentes contém resumo e datas; narrativas maiores ficam no relatório individual. Nenhum endpoint de terceiro ou segredo MFA é necessário para exportar.

## Relatório e revisão

A revisão estruturada reutiliza o POSTMORTEM existente, mantendo transação, autorização e auditoria no servidor. Campos de impacto, causa/evidências e ações/responsável/prazo compõem um texto legível; não introduzir tabelas sem necessidade. Atualização de revisão existente exige confirmação no formulário; versões anteriores permanecem na timeline auditável da aplicação.

Relatório usa dados conhecidos: datas, duração, resolução, revisão e eventos. Causa e impacto não são inferidos automaticamente. TXT é portátil e preserva texto literal; PDF usa impressão do navegador, com CSS próprio, sem renderizar HTML fornecido pelo usuário e sem uma dependência de PDF no servidor. Compartilhamento é uma decisão manual do usuário, pois comentários podem conter informações internas.

## Demonstração guiada

Somente ADMIN inicia o cenário do alvo fixo demo. Serviço exclusivo com configuração conhecida; não reconfigurar monitores arbitrários. Etapas confirmadas por checagens/incidentes retornados pela API, nunca apenas pelo tempo transcorrido. O roteiro visual é local à tela; dados de negócio continuam no PostgreSQL. Manutenções são respeitadas e não removidas pelo guia. Interrupção solicita recuperação e permite reiniciar o acompanhamento.

## Falhas operacionais

Um compose independente cria um projeto de nome aleatório e recursos de laboratório identificados por label. O script recusa execução sem flag explícita e não aceita URL, banco ou comandos de produção. Interrupção abrupta da API testa lease persistido/expiração, login após restart e preservação de outbox; parar/reiniciar PostgreSQL testa readiness 503, retomada de checagens e ausência de duplicatas. SMTP fica desabilitado nesse ensaio; entrega de e-mail é coberta separadamente.

A mesma sequência de asserções pode ser exercitada com adaptador nativo isolado no ambiente de validação. Ferramentas e adaptações do sandbox não são entregues. Resultado nativo não substitui a execução dos containers ou o CI remoto.
