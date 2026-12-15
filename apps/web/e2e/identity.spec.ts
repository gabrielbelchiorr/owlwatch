import { expect, test } from '@playwright/test';

test('creates organization, signs in, reads real audit and signs out', async ({
  page,
}, testInfo) => {
  const errors: string[] = [];
  page.on('pageerror', (error) => errors.push(error.message));
  const initialCsrf = (await (await page.request.get('/api/v1/auth/csrf')).json()) as {
    token: string;
  };
  const anonymousCookie = (await page.context().cookies()).find(
    (cookie) => cookie.name === 'OWLWATCH_SESSION',
  );
  await page.goto('/');
  await page.getByRole('button', { name: 'Criar workspace', exact: true }).click();
  await page.getByLabel('Seu nome').fill('Gabriel Demo');
  await page.getByLabel('Organização', { exact: true }).fill('Interview Lab');
  const email = `demo-${testInfo.project.name}-${Date.now()}@example.test`;
  await page.getByLabel('E-mail').fill(email);
  await page.getByLabel('Senha', { exact: true }).fill('uma frase exclusiva para demonstracao');
  await page.getByRole('button', { name: 'Criar meu workspace' }).click();
  await expect(page.getByRole('heading', { name: 'Sua operação, em perspectiva.' })).toBeVisible();
  await expect(page.getByText('API disponível', { exact: true })).toBeVisible();
  const authenticatedCookie = (await page.context().cookies()).find(
    (cookie) => cookie.name === 'OWLWATCH_SESSION',
  );
  expect(authenticatedCookie?.value).not.toBe(anonymousCookie?.value);
  expect(authenticatedCookie?.httpOnly).toBe(true);
  expect(authenticatedCookie?.sameSite).toBe('Lax');
  const staleCsrf = await page.request.post('/api/v1/auth/logout', {
    headers: { 'X-CSRF-TOKEN': initialCsrf.token },
  });
  expect(staleCsrf.status()).toBe(403);
  expect(await page.evaluate(() => document.cookie)).not.toContain('OWLWATCH_SESSION');
  expect(await page.evaluate(() => localStorage.length)).toBe(0);
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(
    page.viewportSize()!.width,
  );
  if (testInfo.project.name === 'mobile')
    await page.getByRole('button', { name: 'Abrir navegação' }).click();
  await page.getByRole('link', { name: 'Atividade da conta', exact: true }).click();
  await expect(page.getByRole('cell', { name: 'Workspace criado' })).toBeVisible();
  await expect(page.getByRole('cell', { name: 'Acesso ao workspace' })).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(
    page.viewportSize()!.width,
  );
  if (testInfo.project.name === 'mobile')
    await page.getByRole('button', { name: 'Abrir navegação' }).click();
  await page.getByRole('button', { name: 'Sair da conta' }).click();
  await expect(page.getByRole('heading', { name: 'Bom ter você por aqui.' })).toBeVisible();
  await page.reload();
  await expect(page.getByRole('heading', { name: 'Bom ter você por aqui.' })).toBeVisible();
  expect(errors).toEqual([]);
});
