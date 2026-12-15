import { expect, test } from '@playwright/test';
import { formLogin } from './helpers';
test('guided interview confirms stages only from actual probes and a recovered incident', async ({
  page,
}) => {
  test.skip(process.env.OP_TEST_DEMO !== 'true', 'Exige simulador isolado.');
  test.setTimeout(150000);
  await formLogin(page);
  await page.goto('/demo-guide');
  await page.getByRole('button', { name: 'Iniciar cenário guiado' }).click();
  await expect(page.getByText('5 de 5 etapas confirmadas.', { exact: true })).toBeVisible({
    timeout: 125000,
  });
  const stages = page.getByRole('list', { name: 'Etapas observadas' });
  await expect(stages.getByText('Confirmado por dados')).toHaveCount(5);
  await expect(page.getByRole('link', { name: 'Investigar o serviço' })).toBeVisible();
});
