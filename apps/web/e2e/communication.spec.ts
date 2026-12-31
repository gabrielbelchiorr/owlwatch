import { expect, test } from '@playwright/test';
import AxeBuilder from '@axe-core/playwright';
import { formLogin } from './helpers';

test('public page, reports, dependencies and quick search work end to end', async ({
  page,
}, info) => {
  test.skip(process.env.OP_TEST_DEMO !== 'true', 'Exige laboratório isolado.');
  const check = async () => {
    expect(
      (await new AxeBuilder({ page }).withTags(['wcag2a', 'wcag2aa', 'wcag21aa']).analyze())
        .violations,
    ).toEqual([]);
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(
      page.viewportSize()!.width,
    );
  };
  await formLogin(page);
  const csrf = await (await page.request.get('/api/v1/auth/csrf')).json();
  const headers = { 'X-CSRF-TOKEN': csrf.token };
  const slug = `estado-${info.project.name}-${Date.now()}`;
  const saved = await page.request.put('/api/v1/status-page', {
    headers,
    data: { slug, title: 'Estado do laboratório', enabled: true },
  });
  expect(saved.status()).toBe(200);
  // Uma tarefa que nunca sinalizou não é cobrada: aparece na página sem abrir incidentes.
  const name = 'Público ' + slug;
  const created = await page.request.post('/api/v1/services', {
    headers,
    data: {
      name,
      endpoint: 'heartbeat',
      environment: 'STAGING',
      description: '',
      ownerName: '',
      tags: '',
      criticality: 'LOW',
      intervalSeconds: 3600,
      timeoutMs: 2500,
      latencyThresholdMs: 500,
      expectedStatus: 200,
      expectedContent: '',
      contentMode: 'CONTAINS',
      failureThreshold: 3,
      graceSeconds: 300,
      runbook: '',
      sloTarget: 99,
      enabled: true,
      publicVisible: true,
    },
  });
  expect(created.status()).toBe(200);
  const service = await created.json();

  await page.goto('/settings');
  const title = 'Aviso ' + info.project.name;
  await page.getByLabel('Título do aviso').fill(title);
  await page.getByLabel('Texto do aviso').fill('Manutenção no domingo.');
  await page.getByRole('button', { name: 'Publicar aviso' }).click();
  await expect(page.getByRole('button', { name: `Remover aviso ${title}` })).toBeVisible();
  await page.getByLabel('Onde receber').selectOption('NTFY');
  await expect(page.locator('code.op-secret')).toContainText('owlwatch-');
  await check();

  await page.goto('/status/' + slug);
  await expect(page.getByRole('heading', { name: 'Estado do laboratório' })).toBeVisible();
  await expect(page.getByText(title, { exact: true })).toBeVisible();
  await expect(page.getByText(name, { exact: true })).toBeVisible();
  await check();
  const badge = await page.request.get(`/api/v1/public/status/${slug}/badge.svg`);
  expect(badge.headers()['content-type']).toContain('image/svg+xml');
  const feed = await page.request.get(`/api/v1/public/status/${slug}/feed.xml`);
  expect(await feed.text()).toContain(title);

  await page.goto('/reports');
  await expect(page.getByRole('region', { name: 'Tabela de disponibilidade' })).toBeVisible();
  await page.getByLabel('Período do relatório').selectOption('90');
  await expect(page.getByRole('columnheader', { name: 'Período anterior' })).toHaveCount(0);
  await check();

  await page.goto('/dependencies');
  await page.getByRole('button', { name: 'Acompanhar GitHub' }).click();
  await expect(page.getByRole('button', { name: 'Remover GitHub' })).toBeVisible({
    timeout: 15000,
  });
  await check();
  await page.getByRole('button', { name: 'Remover GitHub' }).click();
  await expect(page.getByRole('button', { name: 'Acompanhar GitHub' })).toBeVisible();

  await page.keyboard.press('Control+k');
  await page.getByRole('combobox', { name: /Buscar serviço/ }).fill('notificacoes');
  await check();
  await page.keyboard.press('Enter');
  await expect(page.getByRole('heading', { name: 'Notificações', exact: true })).toBeFocused();
  await expect(page.getByRole('dialog')).toHaveCount(0);
  const removed = await page.request.delete('/api/v1/services/' + service.id, { headers });
  expect(removed.ok()).toBe(true);
});
