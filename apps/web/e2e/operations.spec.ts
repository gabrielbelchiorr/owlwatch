import { expect, test, type Page } from '@playwright/test';
import { createHmac } from 'node:crypto';
// Executado apenas com o alvo local isolado; nunca aponta para produção.
test('monitors a demo service, opens one incident, recovers and shows the timeline', async ({
  page,
}, info) => {
  test.skip(process.env.OP_TEST_DEMO !== 'true', 'Requer demo/simulator.py e profile demo.');
  test.setTimeout(120000);
  const errors: string[] = [];
  page.on('pageerror', (e) => errors.push(e.message));
  await page.goto('/');
  await page.getByRole('button', { name: 'Criar workspace', exact: true }).click();
  await page.getByLabel('Seu nome').fill('Gabriel Operations');
  await page.getByLabel('Organização', { exact: true }).fill('Operations Lab');
  await page.getByLabel('E-mail').fill(`ops-${info.project.name}-${Date.now()}@example.test`);
  await page.getByLabel('Senha', { exact: true }).fill('uma frase exclusiva de operacoes');
  await page.getByRole('button', { name: 'Criar meu workspace' }).click();
  await expect(page.getByRole('heading', { name: 'Sua operação, em perspectiva.' })).toBeVisible();
  let csrf = await (await page.request.get('/api/v1/auth/csrf')).json();
  const identity = await (await page.request.get('/api/v1/auth/me')).json();
  expect(
    (
      await page.request.post('/api/v1/account/verification', {
        headers: { 'X-CSRF-TOKEN': csrf.token },
      })
    ).status(),
  ).toBe(200);
  const verification = await mailToken(page, identity.email, 'Confirme');
  expect(
    (
      await page.request.post('/api/v1/account/verify', {
        headers: { 'X-CSRF-TOKEN': csrf.token },
        data: { token: verification },
      })
    ).status(),
  ).toBe(200);
  expect(
    (
      await page.request.put('/api/v1/notifications/preferences', {
        headers: { 'X-CSRF-TOKEN': csrf.token },
        data: { emailEnabled: true, minimumSeverity: 'WARNING' },
      })
    ).status(),
  ).toBe(200);
  const creation = await page.request.post('/api/v1/services', {
    headers: { 'X-CSRF-TOKEN': csrf.token },
    data: {
      name: 'Checkout Interview',
      description: 'Isolated demo',
      endpoint: 'demo:checkout',
      environment: 'STAGING',
      ownerName: 'Operations',
      tags: 'demo',
      criticality: 'HIGH',
      intervalSeconds: 5,
      timeoutMs: 2500,
      latencyThresholdMs: 500,
      expectedStatus: 200,
      expectedContent: 'ok',
      runbook: 'Conferir histórico, HTTP e latência; confirmar recuperação.',
      sloTarget: 99,
      enabled: true,
      publicVisible: false,
    },
  });
  expect(creation.status()).toBe(200);
  const service = await creation.json();
  await page.goto('/services/' + service.id);
  await expect(
    page.getByRole('heading', { name: 'Checkout Interview', exact: true }),
  ).toBeVisible();
  await expect
    .poll(
      async () => {
        const r = await page.request.get('/api/v1/services/' + service.id);
        return (await r.json()).status;
      },
      { timeout: 20000 },
    )
    .toBe('UP');
  const down = await page.request.post('/api/v1/demo/scenario', {
    headers: { 'X-CSRF-TOKEN': csrf.token },
    data: { mode: 'down' },
  });
  expect(down.status()).toBe(200);
  let incidentId = '';
  await expect
    .poll(
      async () => {
        const rows = await (await page.request.get('/api/v1/incidents')).json();
        const active = rows.filter(
          (r: { serviceId: string; status: string }) =>
            r.serviceId === service.id && r.status !== 'RESOLVED',
        );
        incidentId = active[0]?.id ?? '';
        return active.length;
      },
      { timeout: 30000 },
    )
    .toBe(1);
  const ack = await page.request.post(`/api/v1/incidents/${incidentId}/actions`, {
    headers: { 'X-CSRF-TOKEN': csrf.token },
    data: { action: 'ACKNOWLEDGE' },
  });
  expect(ack.status()).toBe(200);
  const recovery = await page.request.post('/api/v1/demo/scenario', {
    headers: { 'X-CSRF-TOKEN': csrf.token },
    data: { mode: 'healthy' },
  });
  expect(recovery.status()).toBe(200);
  await expect
    .poll(
      async () => (await (await page.request.get('/api/v1/incidents/' + incidentId)).json()).status,
      { timeout: 25000 },
    )
    .toBe('RESOLVED');
  await page.goto('/incidents/' + incidentId);
  await expect(
    page.getByText('Recuperação confirmada por duas checagens saudáveis.'),
  ).toBeVisible();
  await expect(
    page.getByText('Conferir histórico, HTTP e latência; confirmar recuperação.', { exact: true }),
  ).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(
    page.viewportSize()!.width,
  );
  await page.goto('/overview');
  await expect(page.getByText('Atualização ao vivo conectada', { exact: true })).toBeVisible({
    timeout: 12000,
  });
  await expect
    .poll(
      async () => {
        const r = await page.request.get('http://127.0.0.1:8025/api/v1/messages');
        const body = await r.json();
        return body.messages.filter(
          (m: { To: { Address: string }[]; Subject: string }) =>
            m.To.some((t) => t.Address === identity.email) && m.Subject.includes('Recuperado'),
        ).length;
      },
      { timeout: 15000 },
    )
    .toBeGreaterThan(0);
  if (info.project.name === 'desktop') {
    const setup = await (
      await page.request.post('/api/v1/account/mfa/begin', {
        headers: { 'X-CSRF-TOKEN': csrf.token },
        data: { password: 'uma frase exclusiva de operacoes' },
      })
    ).json();
    const enabled = await page.request.post('/api/v1/account/mfa/confirm', {
      headers: { 'X-CSRF-TOKEN': csrf.token },
      data: { code: totp(setup.secret) },
    });
    expect(enabled.status()).toBe(200);
    const recoveryCodes = (await enabled.json()).recoveryCodes;
    expect(recoveryCodes).toHaveLength(10);
    expect((await page.request.get('/api/v1/auth/me')).status()).toBe(200);
    csrf = await (await page.request.get('/api/v1/auth/csrf')).json();
    expect(
      (
        await page.request.post('/api/v1/auth/logout', { headers: { 'X-CSRF-TOKEN': csrf.token } })
      ).status(),
    ).toBe(204);
    await page.goto('/');
    await page.getByLabel('E-mail').fill(identity.email);
    await page.getByLabel('Senha', { exact: true }).fill('uma frase exclusiva de operacoes');
    await page.getByLabel('Código MFA, se ativado').fill(recoveryCodes[0]);
    await page.getByRole('button', { name: 'Entrar no workspace' }).click();
    await expect(
      page.getByRole('heading', { name: 'Sua operação, em perspectiva.' }),
    ).toBeVisible();
  }
  expect(errors).toEqual([]);
});
test('public demo is server-enforced read only', async ({ page }) => {
  test.skip(process.env.OP_TEST_DEMO !== 'true', 'Requer demo isolada.');
  await page.goto('/');
  await page.getByRole('button', { name: 'Explorar demonstração somente leitura' }).click();
  await expect(page.getByRole('heading', { name: 'Sua operação, em perspectiva.' })).toBeVisible();
  const token = await (await page.request.get('/api/v1/auth/csrf')).json();
  const response = await page.request.post('/api/v1/account/revoke-sessions', {
    headers: { 'X-CSRF-TOKEN': token.token },
  });
  expect(response.status()).toBe(403);
  const user = await (await page.request.get('/api/v1/auth/me')).json();
  expect(user.role).toBe('VIEWER');
});

async function mailToken(page: Page, email: string, subject: string): Promise<string> {
  let id = '';
  await expect
    .poll(
      async () => {
        const data = await (await page.request.get('http://127.0.0.1:8025/api/v1/messages')).json();
        id =
          data.messages.find(
            (m: { ID: string; To: { Address: string }[]; Subject: string }) =>
              m.To.some((t) => t.Address === email) && m.Subject.includes(subject),
          )?.ID ?? '';
        return id;
      },
      { timeout: 15000 },
    )
    .not.toBe('');
  const message = await (
    await page.request.get('http://127.0.0.1:8025/api/v1/message/' + id)
  ).json();
  const token = message.Text.match(/#token=([A-Za-z0-9_-]+)/)?.[1];
  expect(token).toBeTruthy();
  return token;
}
function totp(secret: string): string {
  let value = 0,
    bits = 0;
  const bytes: number[] = [];
  for (const c of secret) {
    value = (value << 5) | 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567'.indexOf(c);
    bits += 5;
    if (bits >= 8) {
      bytes.push((value >> (bits - 8)) & 255);
      bits -= 8;
    }
  }
  const counter = Buffer.alloc(8);
  counter.writeBigUInt64BE(BigInt(Math.floor(Date.now() / 30000)));
  const digest = createHmac('sha1', Buffer.from(bytes)).update(counter).digest(),
    offset = digest[19] & 15;
  return String((digest.readUInt32BE(offset) & 0x7fffffff) % 1000000).padStart(6, '0');
}
