import { useState, type FormEvent } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import {
  ArrowRight,
  ArrowUpRight,
  Check,
  Eye,
  EyeOff,
  LockKeyhole,
  Radio,
  ShieldCheck,
} from 'lucide-react';
import { api, ApiError } from '../../lib/api';
import { Brand, Button, ErrorNotice } from '../../components/ui';

export function AuthPage({
  demoEnabled = false,
  onDemo,
  demoPending = false,
}: {
  demoEnabled?: boolean;
  onDemo?: () => void;
  demoPending?: boolean;
}) {
  const [mode, setMode] = useState<'login' | 'register'>('login');
  const [showPassword, setShowPassword] = useState(false);
  const client = useQueryClient();
  const mutation = useMutation({
    mutationFn: async (data: {
      displayName: string;
      email: string;
      password: string;
      organizationName: string;
      code: string;
    }) => {
      if (mode === 'register') await api.register(data);
      await api.login(data.email, data.password, data.code);
      return api.me();
    },
    onSuccess: (user) => {
      client.removeQueries({ predicate: (q) => q.queryKey[0] !== 'session' });
      client.setQueryData(['session'], user);
    },
  });

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const data = new FormData(event.currentTarget);
    mutation.mutate({
      displayName: String(data.get('displayName') ?? ''),
      email: String(data.get('email') ?? '').trim(),
      password: String(data.get('password') ?? ''),
      organizationName: String(data.get('organizationName') ?? ''),
      code: String(data.get('code') ?? ''),
    });
  }

  function changeMode() {
    setMode(mode === 'login' ? 'register' : 'login');
    mutation.reset();
  }

  return (
    <main className="auth-layout">
      <section className="auth-story" aria-label="Owlwatch, visibilidade operacional">
        <Brand />
        <div className="story-main">
          <span className="eyebrow">
            <span className="tiny-dot" /> OPERAÇÃO COM CONTEXTO
          </span>
          <h1>
            Menos ruído.
            <br />
            Mais <span>clareza.</span>
          </h1>
          <p>
            Um lugar para acompanhar seus serviços, entender falhas e cuidar do que mantém sua
            operação em movimento.
          </p>
          <div className="signal-card" aria-hidden="true">
            <div className="signal-header">
              <span>
                <Radio size={15} /> VISÃO OPERACIONAL
              </span>
              <span className="signal-tag">OWLWATCH</span>
            </div>
            <div className="signal-flow">
              <div className="signal-node">
                <span className="node-dot" /> Observar
              </div>
              <div className="flow-line" />
              <div className="signal-node">
                <span className="node-dot" /> Entender
              </div>
              <div className="flow-line" />
              <div className="signal-node">
                <Check size={13} /> Agir
              </div>
            </div>
            <div className="signal-footer">
              <span>Da detecção à recuperação.</span>
              <ArrowUpRight size={17} />
            </div>
          </div>
        </div>
        <div className="story-bottom">
          <span>
            <ShieldCheck size={16} /> Acesso seguro ao seu workspace
          </span>
          <span>01 / FOUNDATION</span>
        </div>
      </section>

      <section className="auth-form-side">
        <div className="mobile-brand">
          <Brand />
        </div>
        <div className="auth-form-wrap">
          <div className="auth-icon">
            <LockKeyhole size={21} aria-hidden="true" />
          </div>
          <span className="eyebrow">SEU WORKSPACE</span>
          <h2>{mode === 'login' ? 'Bom ter você por aqui.' : 'Sua operação começa aqui.'}</h2>
          <p className="auth-description">
            {mode === 'login'
              ? 'Entre para continuar de onde parou.'
              : 'Crie uma conta e um espaço para sua equipe.'}
          </p>
          <form
            onSubmit={submit}
            className="auth-form"
            aria-label={mode === 'login' ? 'Entrar' : 'Criar conta'}
          >
            {mode === 'register' && (
              <>
                <label htmlFor="displayName">
                  Seu nome
                  <input
                    id="displayName"
                    name="displayName"
                    autoComplete="name"
                    required
                    minLength={2}
                    maxLength={100}
                    placeholder="Como podemos chamar você?"
                  />
                </label>
                <label htmlFor="organizationName">
                  Organização
                  <input
                    id="organizationName"
                    name="organizationName"
                    autoComplete="organization"
                    required
                    minLength={2}
                    maxLength={100}
                    placeholder="Nome da sua equipe"
                  />
                </label>
              </>
            )}
            <label htmlFor="email">
              E-mail
              <input
                id="email"
                name="email"
                type="email"
                autoComplete="username"
                required
                maxLength={254}
                placeholder="voce@empresa.com"
              />
            </label>
            <label htmlFor="password">
              Senha
              <span className="password-input">
                <input
                  id="password"
                  name="password"
                  type={showPassword ? 'text' : 'password'}
                  autoComplete={mode === 'login' ? 'current-password' : 'new-password'}
                  required
                  minLength={mode === 'register' ? 15 : 1}
                  maxLength={64}
                  aria-describedby={mode === 'register' ? 'password-hint' : undefined}
                  placeholder={mode === 'register' ? 'Uma frase longa e exclusiva' : 'Sua senha'}
                />
                <button
                  type="button"
                  className="password-toggle"
                  onClick={() => setShowPassword(!showPassword)}
                  aria-label={showPassword ? 'Ocultar senha' : 'Mostrar senha'}
                >
                  {showPassword ? <EyeOff size={18} /> : <Eye size={18} />}
                </button>
              </span>
            </label>
            {mode === 'login' && (
              <label htmlFor="mfa-code">
                Código MFA, se ativado
                <input
                  id="mfa-code"
                  name="code"
                  autoComplete="one-time-code"
                  maxLength={16}
                  placeholder="Código de seis dígitos ou de recuperação"
                />
              </label>
            )}
            {mode === 'register' && (
              <p id="password-hint" className="field-hint">
                Use de 15 a 64 caracteres, até 72 bytes UTF-8. Prefira uma frase exclusiva.
              </p>
            )}
            {mutation.error && (
              <ErrorNotice>
                {mutation.error instanceof ApiError && mutation.error.status === 401
                  ? 'E-mail ou senha inválidos.'
                  : mutation.error.message}
              </ErrorNotice>
            )}
            <Button type="submit" pending={mutation.isPending}>
              {mode === 'login' ? 'Entrar no workspace' : 'Criar meu workspace'}
              <ArrowRight size={17} aria-hidden="true" />
            </Button>
          </form>
          <p className="auth-switch">
            {mode === 'login' ? 'Primeiro acesso?' : 'Já tem uma conta?'}{' '}
            <button type="button" onClick={changeMode} disabled={mutation.isPending}>
              {mode === 'login' ? 'Criar workspace' : 'Entrar'}
            </button>
          </p>
          {mode === 'login' && (
            <a className="op-recovery-link" href="/recover">
              Esqueci minha senha
            </a>
          )}
          {demoEnabled && (
            <Button variant="secondary" pending={demoPending} onClick={onDemo}>
              Explorar demonstração somente leitura
            </Button>
          )}
          <div className="auth-security">
            <ShieldCheck size={14} aria-hidden="true" /> Sua sessão fica protegida neste navegador.
          </div>
        </div>
        <footer className="auth-footer">
          Owlwatch <span>Clareza para cada operação.</span>
        </footer>
      </section>
    </main>
  );
}
