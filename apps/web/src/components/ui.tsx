import type { ButtonHTMLAttributes, ReactNode } from 'react';
import { Activity, LoaderCircle } from 'lucide-react';

export function Brand({ compact = false }: { compact?: boolean }) {
  return (
    <span className="brand">
      <span className="brand-symbol">
        <Activity size={21} strokeWidth={2.4} aria-hidden="true" />
      </span>
      {!compact && (
        <span>
          Owl<span className="brand-light">watch</span>
        </span>
      )}
    </span>
  );
}

export function Button({
  children,
  variant = 'primary',
  pending = false,
  className = '',
  ...props
}: ButtonHTMLAttributes<HTMLButtonElement> & {
  variant?: 'primary' | 'secondary' | 'ghost';
  pending?: boolean;
}) {
  return (
    <button
      className={`button button-${variant} ${className}`}
      {...props}
      disabled={props.disabled || pending}
      aria-busy={pending}
    >
      {pending && <LoaderCircle size={16} className="spin" aria-hidden="true" />}
      {children}
    </button>
  );
}

export function ErrorNotice({ children }: { children: ReactNode }) {
  return (
    <div className="error-notice" role="alert">
      {children}
    </div>
  );
}

export function LoadingState({ label = 'Carregando seu workspace…' }: { label?: string }) {
  return (
    <div className="loading-state" role="status">
      <LoaderCircle className="spin" size={23} aria-hidden="true" />
      <span>{label}</span>
    </div>
  );
}
