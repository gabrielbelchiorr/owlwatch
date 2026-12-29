# ADR 0008 · Canais de alerta e deploys ligados a incidentes

Status: aceito e implementado em 29/12/2026.

## Contexto

O Owlwatch detectava a falha, mas avisava só na própria tela e por e-mail, com um texto que não dizia a causa. E a primeira pergunta de quem recebe um alerta, "o que mudou?", dependia de alguém ter anotado o deploy à mão.

## 1. Discord e Slack, sem webhook genérico

Decisão: aceitar apenas o formato exato dos webhooks dos dois provedores. Um webhook para qualquer URL faria o servidor enviar requisições a destinos escolhidos pelo usuário, o problema que o motor de checagem já se esforça para conter. Um provedor novo é um novo padrão de URL e um novo formato de mensagem.

A URL é cifrada com a chave que já protege o MFA, com a finalidade como dado autenticado. O custo: trocar a chave exige recadastrar os canais.

A entrega usa uma outbox própria, gravada na mesma transação do incidente e com o mesmo desenho da de e-mail (claim, lease, tentativas, chave única). Uma tabela única para os dois casos pouparia código, mas misturaria limpeza de tokens de e-mail com regras de canal.

## 2. Deploys pelo CI

Decisão: token por organização, guardado como hash, que só registra deploys. O registro vira uma anotação DEPLOY com versão, e a mesma versão repetida em 10 minutos não duplica, porque pipelines tentam de novo.

A relação com o incidente é temporal: mudanças até 60 minutos antes da abertura. O sistema não afirma causa, e a interface diz isso. A taxa de deploys seguidos de incidente usa a mesma janela e só incidentes automáticos; ela se aproxima da "change failure rate", mas não a substitui.

## 3. Correções da mesma revisão

- Páginas maiores que 32 KB eram dadas como indisponíveis. Agora só os primeiros 32 KB são lidos, e a falha existe apenas se o conteúdo esperado não estiver ali.
- Incidentes manuais ou de serviços pausados podiam ficar impossíveis de resolver, com lembretes de hora em hora. A checagem saudável só é exigida quando pode comprovar algo, e serviço pausado não gera lembrete.
- As mensagens das regras de negócio eram trocadas por um texto genérico. `RuleViolation` marca as que podem ser exibidas; qualquer outra exceção continua genérica.
- O alerta de SLO recalculava sete dias de percentis de todos os serviços a cada minuto. Uma consulta barata dos últimos 30 minutos agora escolhe os candidatos.
