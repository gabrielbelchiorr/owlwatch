# Design system · Owlwatch

Definido antes da implementação das telas. A direção sóbria permanece nas telas operacionais; indicadores usam as amostras do banco e distinguem ausência de dados de saúde.

## Direção

Vigília noturna: tinta azulada ao fundo e luz de lua para ação e foco. Verde, âmbar e vermelho pertencem só ao estado dos serviços; botões e links nunca usam essas cores. Sem rótulos em caixa alta acima dos títulos. Ícone de pulso próprio construído com SVG; ícones funcionais Lucide, sem imagens de terceiros.

| Token | Valor | Uso |
| --- | --- | --- |
| `--canvas` | `#0b0d15` | Fundo |
| `--surface` | `#11141e` | Cards |
| `--surface-raised` | `#1a1e2b` | Hover e inputs |
| `--border` | `#252a3a` | Divisórias |
| `--text` | `#eceff8` | Texto principal |
| `--muted` | `#9ea7bd` | Texto secundário |
| `--action` | `#e7eaf6` | Botão principal |
| `--accent` | `#aab8ff` | Links, foco e séries do gráfico |
| `--ok` | `#6fd3a4` | Saudável |
| `--danger` | `#ff8f98` | Erro |
| `--warning` | `#f0bf6a` | Atenção |
| Raio | 10 / 12 / 16 px | Controles / avisos / painéis |
| Espaço | múltiplos de 4 px | Ritmo de layout |
| Fonte | Hanken Grotesk variável | Servida pelo próprio domínio (exigência da CSP); texto a partir de 12 px |

## Pulso e movimento

- **Pulso:** cada serviço mostra as últimas checagens reais. A altura compara latências do mesmo serviço, a cor é o resultado. A barra nova cresce ao chegar.
- **Anel de status:** abre-se uma vez a cada checagem recebida; não pulsa em repouso.
- **Navegação:** o marcador do menu desliza até a página atual e o conteúdo entra só com deslocamento, sem esmaecer o texto.
- **Skeleton:** o carregamento usa a forma do conteúdo, aparece só após 150 ms e as barras do pulso ondulam até os dados chegarem.
- Títulos recebem foco para o leitor de tela anunciar a página, mas não exibem contorno porque não são controles.

## Componentes e comportamento

- Button: primary, secondary, ghost; foco visível e estado pending; sem controles que aparentem fazer algo inexistente.
- Input: label explícito, autocomplete adequado, instrução persistente e erro associado; senha permite colar e usar gerenciadores.
- Status: texto + símbolo, nunca apenas cor; health vem do endpoint readiness.
- Panel, EmptyState e LoadingState: estados consistentes e legíveis por leitores de tela.
- AppShell: navegação lateral no desktop e navegação compacta no celular; link para pular ao conteúdo.
- AuditTable: dados reais paginados; ADMIN apenas; estado vazio e tratamento de erro.

Respeitar `prefers-reduced-motion`; alvos de interação com pelo menos 40 px. Testar larguras 390 e 1440 px. Acessibilidade automatizada é apoio, não substitui avaliação manual com teclado/leitor de tela.

## Gráficos e telas operacionais

Duas séries SVG de média/p95, seleção por teclado e tabela de apoio. Lacunas permanecem visíveis, sem interpolação de dados ausentes. Status UP/RECOVERING/DEGRADED/DOWN/UNKNOWN/PAUSED têm texto e estilo próprios. Cards mostram amostragem, cobertura estimada e dados desatualizados.

Formulários de serviço, manutenção, incidentes e segurança reutilizam os mesmos tokens, feedback e controles. Tabelas rolam dentro do painel em telas estreitas; não expandem o documento. O indicador SSE também aparece no celular. Zoom de séries e avaliação completa por leitor de tela continuam fora desta validação.
