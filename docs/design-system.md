# Design system · Owlwatch

Definido antes da implementação das telas. A direção sóbria permanece nas telas operacionais; indicadores usam as amostras do banco e distinguem ausência de dados de saúde.

## Direção

Uma mesa de operação discreta: carvão azulado, menta como ação primária, linhas finas e tipografia clara. Sem gradientes, brilho, emojis ou animação contínua. Ícone de pulso próprio construído com SVG; ícones funcionais Lucide, sem imagens de terceiros.

| Token | Valor | Uso |
| --- | --- | --- |
| `--canvas` | `#0c1017` | Fundo |
| `--surface` | `#121822` | Cards |
| `--surface-raised` | `#18212e` | Hover e inputs |
| `--border` | `#2b3747` | Divisórias |
| `--text` | `#edf2f8` | Texto principal |
| `--muted` | `#a0aec0` | Texto secundário |
| `--accent` | `#7dd3b0` | Ação e foco |
| `--danger` | `#f4a0a8` | Erro |
| `--warning` | `#f4cd83` | Atenção |
| Raio | 8 / 12 / 16 px | Controles / cards / painéis |
| Espaço | múltiplos de 4 px | Ritmo de layout |
| Fonte | sistema sans-serif | Sem download ou serviço externo |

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
