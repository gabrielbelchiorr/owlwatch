# Segurança aplicada e condições de publicação

Esta versão tem controles implementados e testes de segurança relevantes. Não é um laudo de pentest nem autorização de produção.

## Identidade e isolamento

Sessão HttpOnly, SameSite=Lax, idle 30 min e Secure forçado em prod; CSRF permanece em login/logout e demais mutações. Cada requisição de usuário verifica no banco se ele está habilitado, se a membership/papel ainda existe e se a versão de sessão coincide. Reset, revogação, mudanças de papel e remoção de membro invalidam sessões anteriores. Troca de organização revalida membership e renova sessão/CSRF.

ADMIN é um papel de equipe, não de operação da plataforma. Telemetria global exige credencial de máquina separada, não publicada pelo proxy web. A demo possui identidade reservada e bloqueio de todas as mutações no servidor, além das restrições de papel.

Senhas usam BCrypt 12, mínimo 15 caracteres, máximo 64 e 72 bytes UTF-8. Tokens de recuperação/verificação/convite são aleatórios, têm somente SHA-256 no registro de identidade, expiram em 30 min e têm consumo transacional de uso único. Tokens presentes em e-mails ficam temporariamente na outbox; corpo é removido após envio. Links usam fragmento para não ir ao access log HTTP e o front o remove do endereço após leitura.

MFA usa TOTP SHA1/30 s/6 dígitos, janela de tolerância de um passo, bloqueio de replay e códigos de recuperação aleatórios com hash. Segredo cifrado AES-256-GCM, chave externa ao banco; sem chave o enrollment não funciona. Ativar MFA revoga outras sessões e renova a atual. Desativar exige senha e fator e encerra sessões. Recuperação de senha não remove MFA.

Convites são vinculados a e-mail, organização e papel; aceitar em outra conta é negado. Quem ainda não tem conta aceita pelo próprio link (`POST /access/invite`): o e-mail vem do token, nunca do formulário, e fica confirmado porque o link chegou a essa caixa. Assim convites funcionam com o cadastro aberto desligado, que é o padrão fora de dev. A confirmação de e-mail também funciona só com o link (`POST /access/verify`), porque o token é de uso único e está vinculado ao usuário.

### Força bruta e IP do cliente (auditoria de 09/11)

O login tem dois limites: 10 tentativas por minuto por IP e **10 falhas em 15 minutos por conta** (e-mail normalizado), contando senha e código TOTP. A chave é o e-mail informado, exista a conta ou não, então o 429 não revela a existência da conta. O custo conhecido é que um atacante consegue bloquear uma conta por 15 minutos; a recuperação de senha continua funcionando. Os limites ficam em memória por instância.

Antes desta rodada, o rate limit usava o IP do par TCP. Atrás do nginx do Compose, todo cliente chegava com o mesmo IP, e 10 logins errados por minuto bloqueavam o login de **todos** os usuários. Agora o nginx sobrescreve `X-Forwarded-For` com `$remote_addr`, e a API só o aceita com `FORWARD_HEADERS_STRATEGY=native`, quando o par TCP é um proxy interno (redes privadas/loopback, pela regex padrão do Tomcat RemoteIpValve). Sem proxy, o padrão continua `none`. Requisito: a API não pode ser alcançável diretamente por clientes não confiáveis em rede privada; no Compose, a porta 8080 fica só em 127.0.0.1. Ver [ADR 0007](adr/0007-audit-hardening.md).

O principal salvo na sessão não carrega o hash bcrypt, e o `toString()` do principal não imprime hash nem e-mail (o padrão de `record` imprimiria em logs de depuração). Alterações de equipe são serializadas por organização para preservar ao menos um administrador. Não há rota para um ADMIN de tenant desativar uma conta globalmente.

## Destinos e SSRF

Por padrão, HTTP/HTTPS só para host em allowlist exata. Com `MONITOR_PUBLIC_INTERNET=true` (opt-in do operador), qualquer nome DNS sintaticamente válido é aceito no cadastro, exceto `localhost` e sufixos internos (`.local`, `.internal`, `.lan`, `.home.arpa`, `.intranet`, `.corp`). As demais camadas não mudam: o nome continua tendo de resolver apenas para IPs públicos, e a conexão é fixada nesses IPs. Em ambos os modos: sem userinfo, fragmento, escapes ambíguos ou redirects. Portas e query strings são aceitas desde a [ADR 0009](adr/0009-monitor-types.md), porque a barreira é o IP público fixado, que vale igualmente para HTTP e TCP. Hostnames e respostas DNS são validados; se qualquer endereço do conjunto é proibido, negar. IPv4/IPv6 privados, loopback, link-local, documentação, multicast, transição e endereços especiais da política são bloqueados, inclusive o IP virtual de plataforma Azure.

HttpClient 5 recebe um resolver que devolve apenas os endereços previamente aprovados; não é feita uma segunda resolução livre pelo transporte. Preserva Host/SNI e validação TLS padrão. Não lê proxies do ambiente, não aceita cookies/headers do visitante, não segue redirects nem retry automático. Cada verificação tem client/conjunto de conexões próprios, leitura do corpo limitada aos primeiros 32 KiB (o restante é descartado sem ser lido), limite de slots e cancelamento de tempo total.

O único bypass para rede de laboratório é o alias `demo:checkout` mapeado a uma URL fixa configurada pelo operador. Não existe `allowPrivate` na API. O bypass é recusado em prod, inclusive com profiles prod+demo. Simulador em rede Docker interna, sem porta publicada e sem URLs recebidas do usuário.

Referência: https://cheatsheetseries.owasp.org/cheatsheets/Server_Side_Request_Forgery_Prevention_Cheat_Sheet.html

## Sinais de tarefas e verificação avulsa

O endereço de sinal (`/ping/{token}`, 256 bits aleatórios) dispensa sessão e CSRF e só registra o sinal daquele monitor. O token fica em texto no banco para poder ser exibido de novo a ADMIN e OPERATOR; ele não aparece nas demais respostas. Se vazar, exclua o monitor e crie outro.

A verificação avulsa exige sessão, passa pela mesma política de destinos do cadastro, aceita 20 chamadas por minuto por usuário e não grava nada. A resposta exibida traz só cabeçalhos de uma lista fixa e o início do corpo, como texto.

## Controles complementares

Queries parametrizadas, DTOs e escaping React; sem HTML arbitrário de comentários/runbooks. CSP no proxy e API, cookies/erros seguros, limite de corpo 16 KiB, rate limiting local de autenticação/recuperação/acesso público e IDs de correlação gerados no servidor. Logs não registram senhas/tokens; SQL warnings com e-mails de constraints são suprimidos. Auditoria é append-only pela aplicação, mas não é armazenamento inviolável contra o proprietário do banco.

## Limites e trabalho da operação antes de publicar

- Configurar egress/firewall no ambiente final e repetir a matriz adversarial DNS/conexão/TLS. Allowlist e transporte fixado não substituem defesa de rede nem revisão independente.
- Configurar HTTPS real, PUBLIC_BASE_URL, SMTP autenticado/STARTTLS, domínios de e-mail e proxies confiáveis. Nunca publicar profiles/overlays dev/demonstrativos como produção.
- O limitador local (por IP e por conta) reinicia com o processo e não é compartilhado entre instâncias. Com mais de uma réplica, mover para o ingress ou para um armazenamento compartilhado. Não escalar sessões em memória sem nova decisão.
- Recuperação usa resposta uniforme e tempo mínimo, mas isso não prova resistência temporal sob todas as cargas. Cadastro retorna conflito para e-mail existente; considerar convite/verificação para cadastro público.
- MFA perdido junto dos códigos exige procedimento assistido fora desta versão; não criar uma rota de bypass. Rotação/backup seguro da chave precisa de procedimento operacional.
- Separar credencial de migração do usuário runtime com privilégio mínimo; copiar backups e chave MFA para armazenamento externo protegido; ensaiar restauração.
- Executar análise Java/imagens/licenças, revisão independente e testes na infraestrutura final. SBOM e npm audit são evidências parciais, não certificação de segurança.
- Nenhuma URL, conta ou credencial de terceiros foi integrada. A carga é exclusivamente de laboratório.


## Exportação e indisponibilidade da identidade

CSV mantém autorização por tenant/recurso no servidor, consulta limitada, cutoff temporal e no-store. Texto potencialmente interpretável como fórmula é neutralizado; reduzir o período quando houver truncamento. O relatório individual continua autenticado e pode conter texto interno registrado por membros; não é um compartilhamento público automático.

Durante indisponibilidade do banco, o filtro de autorização responde 503 e não entrega dados nem revoga a sessão por engano. Os endpoints públicos de health têm correspondência exata e GET/HEAD independentes desse filtro; o próprio Actuator avalia o banco no readiness. Testes de regressão e ensaio real documentados na validação de 04/11.

## Canais de alerta e ingestão de deploys

A URL de um webhook é uma credencial: fica cifrada com AES-256-GCM (finalidade autenticada, separada dos segredos MFA), não volta na API, não vai para logs e só ADMIN gerencia. O cadastro aceita apenas o formato exato dos endereços do Discord, Slack, Google Chat, Telegram e ntfy; não é um webhook genérico, então o recurso não cria um novo caminho de SSRF. Sem redirects, com tempo máximo de conexão e resposta. Menções em nomes de serviço são neutralizadas. No ntfy, quem conhece o tópico lê os alertas, então ele é sorteado com 96 bits.

As dependências externas vêm de um catálogo fixo no código, sem URL digitada, com limite de tempo e de tamanho e sem redirects ([ADR 0010](adr/0010-communication-and-dependencies.md)). A página pública expõe só nomes, estados, datas e os avisos escritos para o público.

Tokens `owl_…` têm 256 bits aleatórios e só o hash SHA-256 é guardado. Eles servem apenas para registrar deploys nos serviços da própria organização; não leem dados. A rota não usa a sessão, por isso dispensa CSRF, e aceita 60 chamadas por minuto por token. Um token vazado permite registrar deploys falsos: revogar em Equipe e segurança.
