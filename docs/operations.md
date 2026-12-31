# Operação local e preparação de produção

## Iniciar, parar e inspecionar

Usar os comandos do README. `docker compose ... down` preserva volumes; `-v` apaga dados locais. Não alterar POSTGRES_PASSWORD de um volume existente esperando que a senha do banco mude automaticamente.

A aplicação usa uma instância web e PostgreSQL. O scheduler e a outbox retomam trabalho vencido após leases expirarem. Monitorar atraso do scheduler, serviços sem dados recentes, erros de processamento, pool JDBC, heap e fila de e-mails. Não expor Prometheus, Grafana, Mailpit ou banco diretamente à internet.

Grafana é provisionado com datasource Prometheus e dez painéis de JVM/HTTP/JDBC/motor/mail. Oito regras Prometheus detectam indisponibilidade da API, scheduler parado, erros de processamento e pressão de heap. Encaminhamento de alertas de infraestrutura para um destino externo exige configuração operacional adicional; alertas de serviços já usam a central/outbox do Owlwatch.

## Backups e restauração

Instalar ferramentas PostgreSQL compatíveis com o servidor. Scripts não usam senha na linha de comando; `PGPASSWORD` deve vir do ambiente secreto. Não enviar dumps, segredos ou dados pessoais ao Git.

```bash
export PGHOST=localhost PGPORT=5432 PGUSER=owlwatch PGDATABASE=owlwatch
# Definir PGPASSWORD no ambiente sem gravá-lo no histórico.
sh scripts/backup.sh /caminho/novo-backup.dump
```

O script recusa sobrescrever arquivo. Criar previamente um banco **isolado** `owlwatch_restore_test`, depois:

```bash
export PGDATABASE=owlwatch_restore_test ALLOW_RESTORE_TEST=true
sh scripts/restore-test.sh /caminho/novo-backup.dump
```

A restauração recusa destino sem o sufixo `_restore_test` e sem confirmação explícita via variável. Verificar schema, contagens, integridade e consultas antes de considerar o backup útil. A chave MFA é um segredo separado: dump sozinho não basta para recuperar fatores criptografados. Agendamento e cópia externa devem ser configurados na hospedagem aprovada.

## Retenção

A cada hora UTC, consolidar buckets horários e apagar os resultados brutos mais antigos que sete dias em lotes de 5 mil, até 400 lotes por execução. Agregados ficam 90 dias; notificações 90; outbox sete dias; tokens expirados são removidos depois de um dia. Cada lote tem a própria transação; se sobrar trabalho, o log registra `retention_backlog_remaining`.

## Canais de alerta

O envio sai do servidor para `discord.com`, `discordapp.com`, `hooks.slack.com`, `chat.googleapis.com`, `api.telegram.org` ou `ntfy.sh` na porta 443, conforme os canais cadastrados; liberar esses destinos se houver egress filtrado. São até seis tentativas com espera crescente, respeitando `Retry-After`; 401, 403 e 404 encerram a entrega na primeira. Acompanhar `owlwatch_channel_deliveries_total{outcome}`. `CHANNELS_ENABLED=false` interrompe os envios. Trocar a chave `OWLWATCH_MFA_KEY` invalida as URLs guardadas: recadastrar os canais.

As dependências acompanhadas são lidas a cada 5 minutos nas páginas oficiais listadas em `Provider.java`, também na porta 443.

## Critérios antes de deploy

1. Revisão do diff concluída e pipeline remoto aprovado.
2. Hospedagem/domínio/custos aprovados e backup do banco anterior, se existir.
3. HTTPS, cookies Secure, trusted proxy, SMTP e egress comprovados.
4. Usuário de banco runtime com privilégio mínimo, credencial de migração separada e limites de recursos.
5. Testcontainers/PostgreSQL 17 e imagens Docker validados no ambiente final.
6. Demo pública somente leitura com alvos fixos; sem dados reais ou controles de caos expostos ao visitante.
7. Monitor externo e canal de plantão definidos para detectar queda do host inteiro.

Os testes e ensaios executados ficam registrados no CI. Configuração preparada não significa recurso contratado nem aplicação publicada.


## Ensaio descartável de interrupções

Com Docker Engine/Compose acessível, na raiz do projeto:

```bash
python3 scripts/operational_faults.py --allow-local-interruptions --output fault-results.json
```

O script usa `compose.fault-test.yaml`, cria um projeto de nome aleatório com banco **owlwatch_fault_test**, API localhost:18080 e alvo fixo isolado. Exige a flag, verifica labels antes de interromper containers e limpa somente os recursos que criou. Não aceita URL/banco/compose de produção. Se a porta estiver ocupada, escolha outra porta local com `--port`.

Asserções: matar API com lease em andamento; exigir novo login após reinício; observar retomada após expiração do lease; preservar mensagem pendente na outbox; parar banco e observar readiness 503; reiniciar banco e comprovar novas checagens e ausência de duplicatas. SMTP fica desabilitado nesse ensaio: persistência da outbox não significa e-mail enviado.

O teste pode levar alguns minutos, incluindo build e espera pelo lease de 45 segundos. O CI executa o mesmo ensaio e anexa o JSON de resultado.
