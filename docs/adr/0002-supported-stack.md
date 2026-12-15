# ADR 0002 · Versões compatíveis e BOM

Status: aceito em 02/11/2026; versões verificadas em documentação oficial e metadados dos registries.

Decisão: Java 21 LTS, Spring Boot **4.1.2**, Springdoc **3.2.1**, PostgreSQL **17.11** no Compose/Testcontainers, Node **24 LTS**, React **19.3.1**, Vite **8.3.5**, TypeScript **7.0.2**, Tailwind **4.3.3**, TanStack Query **5.105.1**, React Router **7.18.5**. Lockfile npm versionado. Spring Security, Hibernate, Flyway, Mockito, Micrometer e Testcontainers vêm do BOM do Boot; não definir versões conflitantes individualmente.

Atualização em relação ao briefing: Spring Framework 7 requer **JUnit Jupiter 6+** no SpringExtension. O BOM do Boot escolhido gerencia Jupiter **6.0.3**; usar essa versão em vez de forçar JUnit 5. A API de testes continua `org.junit.jupiter`. Boot 3.5 manteria a combinação antiga, mas as linhas com manutenção OSS ativa no momento da verificação são 4.0 e 4.1. Evitar iniciar um projeto novo preso a suporte comercial.

Mockito usa o mock maker de subclasses nos testes: são mocks de interfaces e classes não finais, sem necessidade de anexar um agente à JVM. Isso mantém a suíte executável em ambientes que bloqueiam self-attach.

Consequências: bibliotecas novas exigem cuidado com nomes de starters e módulos Jackson 3. Compilar e testar a combinação é obrigatório. Usar o upgrade de patch do Boot para atualizar o conjunto de dependências; Dependabot prepara revisões, sem merge automático. Não considerar o BOM uma análise de vulnerabilidade.

Fontes:

- https://github.com/spring-projects/spring-boot/wiki
- https://docs.spring.io/spring-boot/system-requirements.html
- https://docs.spring.io/spring-framework/reference/testing/testcontext-framework/support-classes.html
- https://springdoc.org/faq.html
- https://vite.dev/guide/
- https://www.postgresql.org/support/versioning/
- Maven Central e npm registry para existência das versões; execução documentada em `../validation.md`.
