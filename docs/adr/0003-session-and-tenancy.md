# ADR 0003 · Sessão no servidor, mesma origem e tenant

Status: aceito para o MVP.

Decisão: usar sessão Spring Security em cookie HttpOnly `OWLWATCH_SESSION`, SameSite=Lax, Secure obrigatório em `prod`; não guardar credenciais ou bearer tokens em localStorage. API e web aparecem sob uma origem via proxy. CORS não é aberto.

CSRF fica no HttpSession; `/api/v1/auth/csrf` entrega token mascarado em JSON. O cliente envia `X-CSRF-TOKEN` nas mutações. Spring remove o token no login/logout; o cliente descarta sua cópia e busca outro na próxima mutação. Não repetir mutações automaticamente quando houver falha de CSRF.

O principal guarda o ID do usuário, organização e papel. O servidor não usa `organizationId` ou papel enviados pelo cliente como autoridade. Cada cadastro cria seu próprio tenant e ADMIN; nenhuma API pública associa a organização já existente. Consulta de auditoria exige ADMIN e filtra pelo tenant.

Senha: BCrypt custo 12, mínimo 15 caracteres, máximo 64 caracteres e 72 bytes UTF-8 para impedir truncamento. O formato permite evolução futura do encoder; avaliar Argon2id e custo medido antes de produção. Para esta fase, BCrypt evita adicionar um provider criptográfico. Não exigir padrões arbitrários de símbolos.

Consequências: protege o token de sessão contra leitura por scripts, mas XSS ainda pode executar ações no browser; validação, React escaping e CSP continuam relevantes. Sessões em memória restringem a instalação a uma instância. Papéis carregados no login exigem fluxo explícito de revogação antes de disponibilizar mudança de privilégios.
