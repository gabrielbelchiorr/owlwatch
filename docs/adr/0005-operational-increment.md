# ADR 0005 · Incremento operacional

Status: aceito para desenvolvimento local, sujeito às evidências de validação.

Usar JDBC parametrizado nos casos de concorrência e reporting, mantendo JPA na identidade. Isso permite `SKIP LOCKED`, `RETURNING`, índices parciais e percentis PostgreSQL sem criar uma abstração que esconda os invariantes. Ambos participam do mesmo gerenciador transacional/data source.

A aprovação de destino acontece antes da conexão; HttpClient 5 usa um resolver que só devolve o conjunto aprovado, sem redirects, retry ou cookies. O client é descartado por checagem para não reutilizar conexões de outra resolução. O alias de demonstração é fixo no servidor, condicionado ao profile demo e negado em prod, inclusive quando ambos são ativados.

Escolher SVG para as duas séries temporais iniciais, seleção por teclado e tabela acessível. Isso evita uma dependência pesada para poucos gráficos e mantém dados exatos; a decisão pode ser revista se o produto exigir zoom, exportações complexas ou séries muito extensas.

O acesso à telemetria é de máquina, separado de ADMIN do tenant. MFA usa AES-GCM com chave externa ao banco e TOTP validado com prevenção de replay. Versão persistente de sessão permite revogação sem Redis. A sessão HTTP em memória continua restringindo a camada web a uma instância.

Os dados de demonstração e SMTP ficam isolados; o acesso anônimo é somente leitura. Publicação e recursos pagos não são inferidos da autorização para implementar código.
