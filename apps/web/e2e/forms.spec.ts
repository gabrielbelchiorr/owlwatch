import { expect, test } from '@playwright/test';
import { readFile } from 'node:fs/promises';
import AxeBuilder from '@axe-core/playwright';
import { formLogin, action, totp } from './helpers';

test('operational forms, exports, postmortem and MFA use the real API', async ({
  page,
  playwright,
}, info) => {
  test.skip(process.env.OP_TEST_DEMO !== 'true', 'Exige laboratório isolado.');
  test.setTimeout(150000);
  await formLogin(page);
  await page.goto('/services');
  await page.getByRole('button', { name: 'Cadastrar serviço' }).click();
  await expect(page.getByLabel('Nome', { exact: true })).toBeFocused();
  await page.getByLabel('Nome', { exact: true }).fill('Forms ' + info.project.name);
  await page.getByLabel('Endereço do site').fill('demo:checkout');
  await page.getByLabel('Intervalo (segundos)').fill('5');
  await page.getByLabel('Conteúdo esperado na resposta').fill('ok');
  expect(
    (await new AxeBuilder({ page }).withTags(['wcag2a', 'wcag2aa', 'wcag21aa']).analyze())
      .violations,
  ).toEqual([]);
  await page.getByRole('button', { name: 'Salvar serviço' }).click();
  await page.getByRole('link', { name: 'Forms ' + info.project.name, exact: true }).click();
  const serviceId = page.url().split('/').at(-1)!;
  await page.getByRole('button', { name: 'Editar', exact: true }).click();
  await page.getByText('Mais opções', { exact: true }).click();
  await page.getByLabel('Responsável', { exact: true }).fill('Gabriel Operations');
  await page.getByRole('button', { name: 'Salvar serviço' }).click();
  await expect(page.getByText(/Gabriel Operations/).first()).toBeVisible();
  await page.getByLabel('Motivo', { exact: true }).fill('Release da entrevista');
  for (const [label, offset] of [
    ['Início', 3600000],
    ['Fim', 7200000],
  ] as const) {
    const date = new Date(Date.now() + offset);
    const local = new Date(date.getTime() - date.getTimezoneOffset() * 60000)
      .toISOString()
      .slice(0, 16);
    await page.getByLabel(label, { exact: true }).fill(local);
  }
  await page.getByRole('button', { name: 'Agendar janela' }).click();
  await expect(page.getByText('Release da entrevista', { exact: true })).toBeVisible();
  await page.getByRole('button', { name: 'Encerrar janela' }).click();
  await expect(page.getByText(/Release da entrevista.*Cancelada/)).toBeVisible();
  await expect
    .poll(
      async () => (await (await page.request.get('/api/v1/services/' + serviceId)).json()).status,
      { timeout: 20000 },
    )
    .toBe('UP');
  const downloadPromise = page.waitForEvent('download');
  await page.getByRole('button', { name: 'Exportar checagens CSV' }).click();
  const download = await downloadPromise;
  const csv = await readFile((await download.path())!, 'utf8');
  expect(csv).toContain('checked_at');
  expect(csv).toContain('HEALTHY');
  // Deploy informado pelo CI: só o token, sem sessão nem CSRF.
  await page.goto('/settings');
  await page.getByLabel('Nome do token').fill('Pipeline ' + info.project.name);
  await page.getByRole('button', { name: 'Gerar token' }).click();
  const token = await page.locator('code.op-secret').innerText();
  const pipeline = await playwright.request.newContext({ baseURL: info.project.use.baseURL });
  const deploy = await pipeline.post('/api/v1/ingest/deployments', {
    headers: { Authorization: 'Bearer ' + token },
    data: { serviceId, version: 'v2.0.0', description: 'Novo checkout' },
  });
  expect(deploy.status()).toBe(201);
  await pipeline.dispose();
  await action(page, '/api/v1/demo/scenario', { mode: 'down' });
  let incidentId = '';
  await expect
    .poll(
      async () => {
        const rows = await (await page.request.get('/api/v1/incidents')).json();
        incidentId =
          rows.find(
            (i: { serviceId: string; status: string }) =>
              i.serviceId === serviceId && i.status !== 'RESOLVED',
          )?.id ?? '';
        return incidentId;
      },
      { timeout: 30000 },
    )
    .not.toBe('');
  await page.goto('/incidents/' + incidentId);
  await expect(
    page.getByRole('region', { name: 'Mudanças antes do incidente' }).getByText('Deploy · v2.0.0'),
  ).toBeVisible();
  await page.getByRole('button', { name: 'Reconhecer incidente' }).click();
  await expect(page.getByText('Reconhecido', { exact: true })).toBeVisible();
  await page.getByLabel('Comentário ou revisão').fill('HTTP 500 confirmado no laboratório');
  await page.getByRole('button', { name: 'Registrar ação', exact: true }).click();
  await expect(page.getByText('HTTP 500 confirmado no laboratório', { exact: true })).toBeVisible();
  await action(page, '/api/v1/demo/scenario', { mode: 'healthy' });
  await expect(page.getByText('Resolvido', { exact: true })).toBeVisible({ timeout: 25000 });
  await page.getByLabel('Impacto observado').fill('Nenhum usuário real; serviço de laboratório.');
  await page.getByLabel('Causa e evidências').fill('Falha HTTP 500 controlada pelo simulador.');
  await page
    .getByLabel('Ações preventivas, responsável e prazo')
    .fill('Gabriel: validar recuperação até amanhã.');
  await page.getByRole('button', { name: 'Salvar revisão estruturada' }).click();
  await page.getByRole('link', { name: 'Abrir relatório pós-incidente' }).click();
  await expect(
    page
      .getByRole('region', { name: 'Impacto, causa e ações preventivas' })
      .getByText(/Nenhum usuário real/),
  ).toBeVisible();
  const reportDownload = page.waitForEvent('download');
  await page.getByRole('button', { name: 'Baixar relatório TXT' }).click();
  const report = await reportDownload;
  expect(await readFile((await report.path())!, 'utf8')).toContain(
    'Falha HTTP 500 controlada pelo simulador.',
  );
  const pdf = await page.pdf({ format: 'A4' });
  expect(pdf.subarray(0, 4).toString()).toBe('%PDF');
  await page.goto('/settings');
  await page.getByLabel('E-mail do convidado').fill(`invite-${info.project.name}@example.test`);
  await page.getByRole('combobox', { name: 'Papel', exact: true }).selectOption('OPERATOR');
  await page.getByRole('button', { name: 'Enviar convite' }).click();
  await expect(
    page.getByRole('region', { name: 'Membros da equipe' }).getByText('Alteração concluída.'),
  ).toBeVisible();
  await page.getByLabel('Confirme sua senha').fill(process.env.OP_FORM_PASSWORD!);
  await page.getByRole('button', { name: 'Configurar autenticador' }).click();
  const secret = await page.locator('code.op-secret').innerText();
  await page.getByLabel('Código de seis dígitos').fill(totp(secret));
  await page.getByRole('button', { name: 'Ativar MFA', exact: true }).click();
  await expect(page.getByText('Salve seus códigos de recuperação agora.')).toBeVisible();
  const recovery = (await page.locator('pre.op-secret').innerText()).split('\n')[0];
  await page.getByRole('button', { name: 'Já salvei os códigos' }).click();
  await page.getByLabel('Senha atual', { exact: true }).fill(process.env.OP_FORM_PASSWORD!);
  await page.getByLabel('Código atual ou de recuperação').fill(recovery);
  await page.getByRole('button', { name: 'Desativar MFA e encerrar sessões' }).click();
  await expect(page.getByRole('heading', { name: 'Bom ter você por aqui.' })).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(
    page.viewportSize()!.width,
  );
});
