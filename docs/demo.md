# Demonstração reproduzível

## Preparar

Executar o Compose completo do README, com overlays demo e observability e segredos gerados. Usar somente e-mails fictícios `@example.test` e a caixa Mailpit local. Criar conta e confirmar o endereço em Equipe e segurança. Ativar alertas por e-mail.

Cadastrar serviço `Checkout Interview`, endpoint **`demo:checkout`**, ambiente STAGING, intervalo 5 s, timeout 2500 ms, limite 500 ms, HTTP 200 e conteúdo esperado `ok`. Adicionar runbook: conferir timeline, comparar latência/HTTP, reconhecer, atribuir responsável e confirmar recuperação.

## Roteiro de 5 minutos

1. Mostrar dashboard e detalhe do serviço inicialmente saudável.
2. Em Equipe e segurança, executar cenário automático. Ele passa por saudável (20 s), lento (25 s), HTTP 500 (35 s) e recuperação.
3. Mostrar três degradações abrindo WARNING, três falhas escalonando o mesmo incidente a CRITICAL e os alertas na central/Mailpit.
4. Reconhecer e atribuir um membro do tenant. A falha continua visível; ACK não muda o estado do serviço.
5. Após dois sucessos, mostrar resolução automática, timeline preservada e métricas do período. Registrar um postmortem curto com evidência e ação preventiva.
6. Abrir Grafana para o próprio motor/HTTP/JVM e demonstrar uma leitura de métrica por máquina. Cookie de ADMIN não dá acesso à telemetria global.

Janelas de manutenção preservam resultados e excluem a elegibilidade para SLO. Silenciamento suspende notificações até o prazo, com motivo e auditoria. Sem amostragem suficiente, o painel de SLO informa essa limitação.

## Reiniciar cenário

Executar `healthy` no controle do simulador e aguardar dois sucessos. O histórico permanece; uma nova falha abre outro incidente apenas depois de o anterior estar resolvido. Não apagar tabelas para esconder resultados.

O visitante da demo acessa como VIEWER e não pode mutar conta, serviço, incidente ou cenário pelo servidor. A página pública mostra apenas serviços opt-in e nunca endpoint/e-mail/runbook.

## Entrevista

Demonstre o fluxo completo e explique uma decisão de cada camada: React/Query/SSE, Controller/validação, transação/locks PostgreSQL, DNS fixado/SSRF, outbox/retry e cálculo de métricas. Diga quais testes executou, onde rodaram e o que continua pendente.

Nenhuma carga, caos ou monitoramento foi apontado para GOATSKINS ou outro alvo de produção.


## Roteiro guiado na interface

Entre como ADMIN fictício no ambiente demo e abra **Demonstração guiada**. Iniciar cria ou reutiliza um monitor exclusivo chamado “Checkout · entrevista”, com intervalo de cinco segundos e limites conhecidos. Se o monitor foi editado, o roteiro pede revisão em Serviços e não o sobrescreve.

O cenário dura cerca de dois minutos. As cinco etapas só são confirmadas depois de observar checagens e um incidente real: saudável, degradação, falha, incidente, recuperação. Clique em Investigar o serviço ou Abrir incidente para mostrar as evidências. Falha de conexão mantém um aviso; manutenção configurada continua valendo. Interromper solicita modo saudável e permite reiniciar o acompanhamento; aguarde as checagens antes de afirmar recuperação.

O cenário altera o simulador compartilhado do laboratório; outros monitores de `demo:checkout` também observam a mudança. Não usar contas/dados reais. Visitantes VIEWER consultam a aplicação, sem controles do cenário. Recarregar a página reinicia apenas o acompanhamento visual; o histórico permanece no banco.

## Exportação e relatório

Em Serviços, escolha o período e exporte as checagens CSV. Em Incidentes, o CSV usa o estado e o período selecionados, de uma hora a sete dias. O limite de 10 mil linhas é informado quando atingido; reduza o período para obter o restante.

Após resolver um incidente, preencha impacto, causa/evidências e ações/responsável/prazo em **Preparar revisão pós-incidente**. A revisão anterior permanece na timeline, e o formulário exige confirmação para substituí-la. Abra **Relatório pós-incidente**, baixe TXT ou use Imprimir/salvar PDF. Datas, duração, resolução e eventos vêm da API; causa e impacto dependem da investigação registrada. Revise o conteúdo interno antes de compartilhar.

CSV usa vírgula como separador e UTF-8. Se a planilha abrir tudo em uma coluna, use Importar dados e selecione vírgula/UTF-8. Datas do CSV ficam em UTC; a interface e o relatório formatam datas no horário local do navegador.
