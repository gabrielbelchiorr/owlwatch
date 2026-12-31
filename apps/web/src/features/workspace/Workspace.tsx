import { useState, useCallback } from 'react';
import { Dashboard } from '../operations/Dashboard';
import { Services, ServiceDetail } from '../operations/Services';
import { Incidents, IncidentDetail, Notifications } from '../operations/Incidents';
import { IncidentReport } from '../operations/IncidentReport';
import { InstantCheck } from '../operations/InstantCheck';
import { DemoGuide } from '../operations/DemoGuide';
import { useMobileMenu, useNavIndicator, useRouteFocus } from '../../components/accessibility';
import { useLocation } from 'react-router-dom';
import { Settings } from '../operations/Settings';
import { useLiveRefresh } from '../operations/common';
import { NavLink, Navigate, Route, Routes } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Activity,
  ArrowDownToLine,
  CheckCheck,
  ChevronLeft,
  ChevronRight,
  CircleHelp,
  LayoutDashboard,
  ListChecks,
  LogOut,
  Menu,
  Bell,
  SearchCheck,
  CirclePlay,
  Server,
  ShieldCheck,
  X,
} from 'lucide-react';
import { api, type CurrentUser } from '../../lib/api';
import { ListSkeleton } from '../operations/Skeleton';
import { Brand, Button, ErrorNotice } from '../../components/ui';

const roleNames = { ADMIN: 'Administrador', OPERATOR: 'Operador', VIEWER: 'Observador' };
const eventNames: Record<string, string> = {
  ACCOUNT_REGISTERED: 'Workspace criado',
  LOGIN_SUCCEEDED: 'Acesso ao workspace',
  LOGOUT_SUCCEEDED: 'Sessão encerrada',
  SESSIONS_REVOKED: 'Sessões revogadas',
  PASSWORD_RESET: 'Senha redefinida',
  EMAIL_VERIFIED: 'E-mail confirmado',
  MFA_ENABLED: 'MFA ativado',
  MFA_DISABLED: 'MFA desativado',
  INVITATION_CREATED: 'Convite enviado',
  INVITATION_ACCEPTED: 'Convite aceito',
  MEMBER_ROLE_CHANGED: 'Papel de membro alterado',
  MEMBER_REMOVED: 'Membro removido',
  SERVICE_SAVED: 'Serviço salvo',
  SERVICE_PAUSED: 'Monitoramento pausado',
  SERVICE_RESUMED: 'Monitoramento retomado',
  SERVICE_DELETED: 'Serviço excluído',
  SERVICE_ANNOTATED: 'Anotação registrada',
  WINDOW_MAINTENANCE: 'Manutenção agendada',
  WINDOW_SILENCE: 'Silenciamento agendado',
  WINDOW_CANCELLED: 'Janela encerrada',
  INCIDENT_OPENED: 'Incidente aberto manualmente',
  INCIDENT_ACKNOWLEDGE: 'Incidente reconhecido',
  INCIDENT_ASSIGN: 'Responsável atribuído',
  INCIDENT_COMMENT: 'Comentário em incidente',
  INCIDENT_RESOLVE: 'Incidente resolvido',
  INCIDENT_POSTMORTEM: 'Revisão pós-incidente registrada',
  ALERT_CHANNEL_CREATED: 'Canal de alerta adicionado',
  ALERT_CHANNEL_REMOVED: 'Canal de alerta removido',
  INTEGRATION_TOKEN_CREATED: 'Token de integração criado',
  INTEGRATION_TOKEN_REVOKED: 'Token de integração revogado',
  DEPLOY_REGISTERED: 'Deploy informado pelo CI',
  STATUS_PAGE_UPDATED: 'Página pública alterada',
};

const sections: Record<string, string> = {
  overview: 'Visão geral',
  services: 'Serviços',
  incidents: 'Incidentes',
  check: 'Está fora do ar?',
  notifications: 'Notificações',
  settings: 'Equipe e segurança',
  activity: 'Atividade da conta',
  'demo-guide': 'Demonstração guiada',
  guide: 'Primeiros passos',
};

export function Workspace({ user }: { user: CurrentUser }) {
  const [menu, setMenu] = useState(false);
  const closeMenu = useCallback(() => setMenu(false), []);
  useMobileMenu(menu, closeMenu);
  const { pathname } = useLocation();
  useRouteFocus(pathname);
  const nav = useNavIndicator(pathname);
  const client = useQueryClient();
  const live = useLiveRefresh();
  const canEdit = user.role !== 'VIEWER';
  const health = useQuery({ queryKey: ['health'], queryFn: api.health, refetchInterval: 30_000 });
  const logout = useMutation({
    mutationFn: api.logout,
    onSuccess: () => {
      client.setQueryData(['session'], null);
      client.removeQueries({ predicate: (query) => query.queryKey[0] !== 'session' });
    },
  });
  const ready = health.data?.status === 'UP';

  return (
    <div className="app-shell">
      <a className="skip-link" href="#main-content">
        Pular para o conteúdo
      </a>
      <aside className={`sidebar ${menu ? 'sidebar-open' : ''}`} aria-label="Navegação principal">
        <div className="sidebar-brand">
          <Brand />
          <button
            className="icon-button close-menu"
            onClick={() => setMenu(false)}
            aria-label="Fechar navegação"
          >
            <X size={19} />
          </button>
        </div>
        <div className="org-select">
          <span className="org-avatar">{user.organizationName.slice(0, 1).toUpperCase()}</span>
          <span>
            <strong>{user.organizationName}</strong>
            <small>{user.readOnly ? 'Demonstração somente leitura' : 'Organização atual'}</small>
          </span>
        </div>
        <nav ref={nav} onClick={() => setMenu(false)}>
          <span className="nav-indicator" aria-hidden="true" />
          <NavLink to="/overview">
            <LayoutDashboard size={17} /> Visão geral
          </NavLink>
          <NavLink to="/services">
            <Server size={17} /> Serviços
          </NavLink>
          <NavLink to="/incidents">
            <Activity size={17} /> Incidentes
          </NavLink>
          <NavLink to="/check">
            <SearchCheck size={17} /> Está fora do ar?
          </NavLink>
          <NavLink to="/notifications">
            <Bell size={17} /> Notificações
          </NavLink>
          <NavLink to="/settings">
            <ShieldCheck size={17} /> Equipe e segurança
          </NavLink>
          {user.role === 'ADMIN' && (
            <NavLink to="/activity">
              <ListChecks size={17} /> Atividade da conta
            </NavLink>
          )}
          <NavLink to="/demo-guide">
            <CirclePlay size={17} /> Demonstração guiada
          </NavLink>
          <NavLink to="/guide">
            <CircleHelp size={17} /> Primeiros passos
          </NavLink>
        </nav>
        <div className="sidebar-user">
          <span className="user-avatar">{user.displayName.slice(0, 2).toUpperCase()}</span>
          <span>
            <strong>{user.displayName}</strong>
            <small>{roleNames[user.role]}</small>
          </span>
          <button
            className="icon-button"
            onClick={() => logout.mutate()}
            disabled={logout.isPending}
            aria-label="Sair da conta"
          >
            <LogOut size={17} />
          </button>
        </div>
      </aside>
      {menu && (
        <button
          className="menu-backdrop"
          onClick={() => setMenu(false)}
          aria-label="Fechar navegação"
        />
      )}
      <div className="app-main">
        <header className="topbar">
          <div>
            <button
              className="icon-button open-menu"
              onClick={() => setMenu(true)}
              aria-label="Abrir navegação"
              aria-expanded={menu}
            >
              <Menu size={20} />
            </button>
            <span className="breadcrumb">
              <span>{user.organizationName}</span>
              <ChevronRight size={14} aria-hidden="true" />
              <strong>{sections[pathname.split('/')[1]] ?? 'Visão geral'}</strong>
            </span>
          </div>
          <span className={`health-pill ${ready ? 'health-up' : ''}`} role="status">
            <span className="tiny-dot" />
            {health.isPending
              ? 'Verificando API'
              : health.isError
                ? 'API indisponível'
                : ready
                  ? 'API disponível'
                  : 'API em atenção'}
          </span>
        </header>
        <main id="main-content" tabIndex={-1} className="workspace-content">
          {logout.error && (
            <ErrorNotice>Não foi possível encerrar a sessão. Tente novamente.</ErrorNotice>
          )}
          <div className="route-view" key={pathname}>
            <Routes>
              <Route path="/overview" element={<Dashboard name={user.displayName} />} />
              <Route path="/services" element={<Services canEdit={canEdit} />} />
              <Route
                path="/services/:id"
                element={<ServiceDetail canEdit={canEdit} admin={user.role === 'ADMIN'} />}
              />
              <Route path="/check" element={<InstantCheck canEdit={canEdit} />} />
              <Route path="/incidents/:id/report" element={<IncidentReport />} />
              <Route path="/demo-guide" element={<DemoGuide admin={user.role === 'ADMIN'} />} />
              <Route path="/incidents" element={<Incidents canEdit={canEdit} />} />
              <Route path="/incidents/:id" element={<IncidentDetail canEdit={canEdit} />} />
              <Route
                path="/notifications"
                element={<Notifications readOnly={user.readOnly === true} />}
              />
              <Route
                path="/settings"
                element={
                  <Settings admin={user.role === 'ADMIN'} readOnlyDemo={user.readOnly === true} />
                }
              />
              <Route
                path="/activity"
                element={
                  user.role === 'ADMIN' ? <ActivityPage /> : <Navigate to="/overview" replace />
                }
              />
              <Route path="/guide" element={<Guide />} />
              <Route path="*" element={<Navigate to="/overview" replace />} />
            </Routes>
          </div>
        </main>
        <footer className="workspace-footer">
          <span>Owlwatch</span>
          <span>
            {live
              ? 'Atualização ao vivo conectada'
              : 'Reconectando ao vivo · consultas periódicas ativas'}
          </span>
        </footer>
      </div>
    </div>
  );
}

function ActivityPage() {
  const [page, setPage] = useState(0);
  const query = useQuery({ queryKey: ['audit', page], queryFn: () => api.audit(page) });
  return (
    <>
      <div className="page-heading">
        <div>
          <h1>Atividade da conta</h1>
          <p>Ações registradas no workspace da sua organização.</p>
        </div>
        <Button variant="secondary" onClick={() => void query.refetch()} pending={query.isFetching}>
          <ArrowDownToLine size={15} /> Atualizar
        </Button>
      </div>
      <section className="panel">
        <div className="panel-heading">
          <h2>Registro de atividade</h2>
          <span className="subtle-tag">Acesso administrativo</span>
        </div>
        {query.isPending ? (
          <ListSkeleton />
        ) : query.isError ? (
          <div className="panel-body">
            <ErrorNotice>{query.error.message}</ErrorNotice>
          </div>
        ) : (
          <>
            <div
              className="table-scroll"
              tabIndex={0}
              role="region"
              aria-label="Tabela de atividade"
            >
              <table>
                <caption className="sr-only">Atividade auditada da organização</caption>
                <thead>
                  <tr>
                    <th scope="col">Evento</th>
                    <th scope="col">Ator</th>
                    <th scope="col">Data e hora</th>
                  </tr>
                </thead>
                <tbody>
                  {query.data.items.map((item) => (
                    <tr key={item.id}>
                      <td>
                        <span className="table-event">
                          <span className="event-icon">
                            <CheckCheck size={15} />
                          </span>
                          {eventNames[item.action] ?? item.action}
                        </span>
                      </td>
                      <td>{item.actorName ?? (item.actorId ? 'Conta removida' : 'Sistema')}</td>
                      <td>{new Date(item.occurredAt).toLocaleString('pt-BR')}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
            {query.data.items.length === 0 && (
              <p className="panel-body muted">Nenhuma atividade registrada.</p>
            )}
            <div className="table-pagination">
              <span>
                {query.data.total} eventos · Página {page + 1}
              </span>
              <div>
                <Button
                  variant="ghost"
                  disabled={page === 0}
                  onClick={() => setPage(page - 1)}
                  aria-label="Página anterior"
                >
                  <ChevronLeft size={17} />
                </Button>
                <Button
                  variant="ghost"
                  disabled={(page + 1) * query.data.size >= query.data.total}
                  onClick={() => setPage(page + 1)}
                  aria-label="Próxima página"
                >
                  <ChevronRight size={17} />
                </Button>
              </div>
            </div>
          </>
        )}
      </section>
    </>
  );
}

function Guide() {
  return (
    <>
      <div className="page-heading">
        <div>
          <h1>Seu ponto de partida.</h1>
          <p>Conheça o que já está disponível no seu workspace.</p>
        </div>
      </div>
      <div className="guide-grid">
        {[
          {
            icon: ShieldCheck,
            title: 'Acesse com segurança',
            text: 'Entre com sua conta e encerre a sessão ao terminar em um computador compartilhado.',
          },
          {
            icon: ListChecks,
            title: 'Acompanhe os acessos',
            text: 'Administradores consultam em Atividade da conta quem alterou serviços, incidentes, equipe e segurança.',
          },
          {
            icon: Server,
            title: 'Prepare a operação',
            text: 'Cadastre um site, porta, DNS ou tarefa agendada em Serviços. Três falhas seguidas abrem um incidente; duas checagens saudáveis o resolvem.',
          },
        ].map((item) => (
          <section className="panel guide-card" key={item.title}>
            <item.icon size={25} />
            <h2>{item.title}</h2>
            <p>{item.text}</p>
          </section>
        ))}
      </div>
    </>
  );
}
