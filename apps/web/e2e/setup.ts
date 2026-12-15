import { request } from '@playwright/test';
export default async function setup() {
  if (process.env.OP_TEST_DEMO !== 'true') return;
  const context = await request.newContext({ baseURL: 'http://127.0.0.1:8080' });
  try {
    const csrf = await (await context.get('/api/v1/auth/csrf')).json();
    const email = `forms-${Date.now()}@example.test`;
    const password = 'uma frase exclusiva para formularios';
    const response = await context.post('/api/v1/auth/register', {
      headers: { 'X-CSRF-TOKEN': csrf.token },
      data: { displayName: 'Gabriel Forms', organizationName: 'Forms Lab', email, password },
    });
    if (response.status() !== 201)
      throw new Error(`Não foi possível preparar a conta isolada: HTTP ${response.status()}`);
    process.env.OP_FORM_EMAIL = email;
    process.env.OP_FORM_PASSWORD = password;
  } finally {
    await context.dispose();
  }
}
