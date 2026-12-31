import type { ReactNode } from 'react';

/** Anuncia o carregamento uma vez; as formas são só visuais e surgem após 150 ms. */
function Loading({ children }: { children: ReactNode }) {
  return (
    <div role="status">
      <span className="sr-only">Carregando…</span>
      <div className="skeleton" aria-hidden="true">
        {children}
      </div>
    </div>
  );
}
const Bone = ({ width, height = 14 }: { width: string; height?: number }) => (
  <span className="bone" style={{ width, height }} />
);
/** Mesmo desenho do pulso real, com uma onda no lugar das checagens. */
export function PulseSkeleton() {
  return (
    <div className="pulse pulse-loading" aria-hidden="true">
      {Array.from({ length: 32 }, (_, i) => (
        <span key={i} style={{ height: '55%', animationDelay: `${i * 45}ms` }} />
      ))}
    </div>
  );
}
function Rows({ count = 3 }: { count?: number }) {
  return (
    <div className="service-rows">
      {Array.from({ length: count }, (_, i) => (
        <div className="service-row" key={i}>
          <div className="service-identity">
            <span className="beacon" />
            <div className="bone-lines">
              <Bone width="110px" />
              <Bone width="160px" height={11} />
            </div>
          </div>
          <PulseSkeleton />
          <div className="bone-lines">
            <Bone width="64px" />
            <Bone width="44px" height={11} />
          </div>
          <div className="bone-lines">
            <Bone width="84px" />
            <Bone width="60px" height={11} />
          </div>
        </div>
      ))}
    </div>
  );
}
function Band({ className, count }: { className: string; count: number }) {
  return (
    <div className={className}>
      {Array.from({ length: count }, (_, i) => (
        <div className="op-metric" key={i}>
          <Bone width="70%" height={12} />
          <Bone width="45%" height={26} />
        </div>
      ))}
    </div>
  );
}
function Block({ height }: { height: number }) {
  return (
    <div className="panel op-panel bone-panel">
      <Bone width="180px" />
      <Bone width="100%" height={height} />
    </div>
  );
}
export function ServicesSkeleton() {
  return (
    <Loading>
      <div className="panel">
        <Rows />
      </div>
    </Loading>
  );
}
export function DashboardSkeleton() {
  return (
    <Loading>
      <Band className="op-status-cards" count={7} />
      <Band className="op-metrics" count={6} />
      <Block height={260} />
      <div className="panel">
        <Rows />
      </div>
    </Loading>
  );
}
/** Página inteira: título, faixa opcional de números e painéis. */
export function PageSkeleton({ metrics = false }: { metrics?: boolean }) {
  return (
    <Loading>
      <div className="bone-lines bone-heading">
        <Bone width="240px" height={30} />
        <Bone width="320px" />
      </div>
      {metrics && <Band className="op-metrics" count={6} />}
      <Block height={metrics ? 260 : 90} />
      <Block height={90} />
    </Loading>
  );
}
/** Conteúdo de um painel ou de uma lista. */
export function ListSkeleton() {
  return (
    <Loading>
      <div className="bone-lines bone-list">
        {['82%', '64%', '74%', '52%'].map((width) => (
          <Bone key={width} width={width} height={16} />
        ))}
      </div>
    </Loading>
  );
}
