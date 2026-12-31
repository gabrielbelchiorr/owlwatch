import { expect, test } from '@playwright/test';
import AxeBuilder from '@axe-core/playwright';
import { action, formLogin } from './helpers';

test('instant check and scheduled task monitor work end to end', async ({ page }, info) => {
  test.skip(process.env.OP_TEST_DEMO !== 'true', 'Exige laboratório isolado.');
  const axe = async () =>
    expect(
      (await new AxeBuilder({ page }).withTags(['wcag2a', 'wcag2aa', 'wcag21aa']).analyze())
        .violations,
    ).toEqual([]);
  await formLogin(page);
  // O alvo de demonstração é compartilhado: outro teste pode tê-lo deixado em falha.
  await action(page, '/api/v1/demo/scenario', { mode: 'healthy' });
  await page.goto('/check');
  await page.getByLabel('Endereço do site').fill('demo:checkout');
  await page.getByRole('button', { name: 'Verificar', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'demo:checkout está no ar.' })).toBeVisible();
  await expect(page.getByRole('list', { name: 'Tempo de cada etapa' })).toBeVisible();
  await axe();
  await page.getByLabel('Endereço do site').fill('http://10.0.0.1');
  await page.getByRole('button', { name: 'Verificar', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('Destino não autorizado');

  // Único por tentativa: uma repetição não pode esbarrar no serviço da anterior.
  const name = `Backup ${info.project.name} ${Date.now()}`;
  await page.goto('/services');
  await page.getByRole('button', { name: 'Cadastrar serviço' }).click();
  await page.getByLabel('Nome', { exact: true }).fill(name);
  await page.locator('.op-choice').getByText('Tarefa agendada', { exact: true }).click();
  await axe();
  await page.getByRole('button', { name: 'Salvar serviço' }).click();
  await page.getByRole('link', { name, exact: true }).click();
  const signal = await page.locator('pre.op-snippet').first().innerText();
  expect((await page.request.get(signal)).status()).toBe(200);
  // O aviso ao vivo sai a cada 3 s; o prazo cobre a coleta e uma reconexão.
  await expect(page.getByText('Saudável', { exact: true }).first()).toBeVisible({
    timeout: 15000,
  });
  // A própria tarefa avisa que falhou: abre o incidente na hora; o próximo sinal o encerra.
  expect((await page.request.get(signal + '/fail')).status()).toBe(200);
  await page.goto('/incidents');
  await expect(page.getByRole('link', { name: 'Falha em ' + name })).toBeVisible();
  expect((await page.request.get(signal)).status()).toBe(200);
  await page.getByRole('link', { name: 'Falha em ' + name }).click();
  await expect(page.getByText('Resolvido', { exact: true }).first()).toBeVisible({
    timeout: 15000,
  });
  await axe();
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(
    page.viewportSize()!.width,
  );
});
