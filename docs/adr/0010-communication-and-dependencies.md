# ADR 0010 · Comunicação e dependências

Data: 31/12/2026. Estado: aceita.

Contexto: um incidente detectado só ajuda se a notícia chega a quem precisa. Faltavam alertas no celular, uma página pública que respondesse mais do que "no ar", um relatório por período e uma forma de saber se o problema está em outra empresa.

## 1. Canais com formato fixo, sem webhook genérico

Decisão: ntfy, Telegram e Google Chat entram como Discord e Slack ([ADR 0008](0008-channels-and-changes.md)): host fixo, caminho validado por expressão regular e endereço cifrado. Um campo de URL livre seria um pedido HTTP arbitrário partindo do servidor.

O tópico do ntfy é sorteado no navegador (96 bits), porque quem o conhece lê os alertas. Os textos passam pelo servidor público ntfy.sh; quem não aceitar isso deve usar outro canal.

## 2. Dependências: um catálogo, não um endereço

Decisão: o Owlwatch lê a página oficial de status de 31 empresas, todas no formato `summary.json` do Statuspage. O catálogo fica no código pelo mesmo motivo: sem URL digitada, não há SSRF. As respostas são limitadas em tamanho e tempo, sem redirects. Cada página é lida no máximo a cada 5 minutos, uma vez para todas as organizações.

Só a passagem entre normal e problema gera aviso. Uma página que não responde não muda o estado: falta de notícia não é queda do provedor. Durante um incidente aberto, a tela aponta as dependências com problema como pista, não como causa.

Downdetector mede relatos de usuários. Não foi usado: não há API pública e o site recusa acesso automatizado.

## 3. Página pública: mais história, a mesma reserva

Decisão: a página mostra 90 dias por serviço, incidentes dos últimos 14 dias, manutenções e avisos escritos por um administrador, com RSS e selo SVG. Continua opt-in por página e por serviço. Endereços, causas, motivos de manutenção, comentários e responsáveis não saem do servidor; há um teste para isso.

## 4. "No ar" inclui resposta lenta

Decisão: o relatório conta como fora do ar só as falhas. A lentidão já tem a própria meta, o SLO. O percentual é arredondado para baixo: 99,996% nunca aparece como 100%. Os agregados duram 90 dias, então o relatório de 90 dias não tem período anterior para comparar.

O resumo semanal sai às segundas, 11h UTC. Se o servidor estava desligado, sai quando ele voltar, e a chave da semana impede um segundo envio.

## Limites aceitos

- O aviso do navegador depende de uma aba aberta. Avisos com o navegador fechado exigiriam Web Push e um serviço externo; o ntfy cobre esse caso.
- A leitura de dependências depende do que cada empresa publica, e páginas de status costumam atrasar.
- Rodando só em localhost, a página pública e o selo só abrem neste computador.
