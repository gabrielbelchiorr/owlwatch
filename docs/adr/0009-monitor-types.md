# ADR 0009 · Novos tipos de monitor e diagnóstico da falha

Status: aceito e implementado em 31/12/2026.

## Contexto

O Owlwatch só checava HTTP em portas padrão. Comparado a UptimeRobot, Better Stack, StatusCake e Is It Down Right Now, faltavam portas, DNS, tarefas agendadas e vencimento de domínio, além de uma verificação avulsa sem cadastro. Faltava também explicar a falha: em qual etapa o tempo foi gasto e o que o servidor respondeu.

## 1. O tipo vem do endereço

Decisão: `https://…`, `tcp://host:porta`, `dns://host/TIPO` e o literal `heartbeat` na coluna `endpoint` que já existia. Uma coluna de tipo poderia discordar do endereço. O motor, os leases, os incidentes e a retenção continuam os mesmos para todos.

## 2. Portas e query string liberadas, destinos não

Portas diferentes de 80/443 e query strings passam a ser aceitas em HTTP. A defesa contra SSRF nunca dependeu delas: o que protege a rede interna é exigir IPs públicos depois do DNS e conectar só a eles, e isso vale também para TCP. O risco novo é usar o Owlwatch para sondar portas de terceiros. Ele é contido pelo intervalo mínimo de 30 s, pelo limite de 100 monitores e por 20 verificações avulsas por minuto. A checagem TCP só abre a conexão; não envia nem lê dados.

Query strings costumam carregar chaves. A interface não impede isso, então o endereço continua fora dos logs e da página pública.

## 3. Heartbeat: o silêncio é a falha

A tarefa acessa `/api/v1/ping/{token}` ao terminar. O mesmo agendador cobra o prazo (intervalo mais tolerância). Um monitor que nunca recebeu sinal não é cobrado, porque ainda está sendo configurado. Aqui uma falha basta para abrir o incidente e um sinal basta para fechá-lo: não há oscilação de rede a filtrar.

O token fica em texto no banco, ao contrário dos tokens de integração, porque o endereço precisa ser consultado de novo na tela. Ele só permite enviar o sinal daquele monitor.

## 4. A queda da própria internet não é queda do site

Rodando em um computador pessoal, uma queda do provedor derrubaria todos os monitores ao mesmo tempo. Antes de aceitar uma falha de rede, o motor testa a conexão com dois endereços públicos (1.1.1.1 e 8.8.8.8, porta 443, sem enviar dados). Se nenhum responde, a checagem é descartada em vez de virar falha. A proteção só vale se eles já responderam alguma vez; em uma rede que os bloqueia, ela esconderia falhas reais. `CONNECTIVITY_CHECK=false` desliga.

## 5. Evidência guardada no incidente

Na abertura, o incidente guarda o status, uma lista fixa de cabeçalhos seguros e os primeiros 1.500 caracteres da resposta. Cookies e os demais cabeçalhos ficam de fora. É texto, exibido sem interpretar HTML.

## Limites aceitos

- As checagens saem de um único lugar. Não há confirmação por várias regiões.
- Não há ping ICMP: exigiria privilégio de rede no container. A checagem de porta cobre o caso comum.
- O vencimento do domínio depende de RDAP; algumas extensões não publicam essa data.
