import { expect, test } from '@playwright/test';
import AxeBuilder from '@axe-core/playwright';
test('workspace routes have labelled controls and mobile navigation retains keyboard focus', async ({
  page,
}, info) => {
  test.skip(process.env.OP_TEST_DEMO !== 'true', 'Exige demo local.');
  await page.goto('/');
  await page.getByRole('button', { name: 'Explorar demonstração somente leitura' }).click();
  await expect(page.getByRole('heading', { name: 'Sua operação, em perspectiva.' })).toBeVisible();
  for (const path of [
    '/overview',
    '/services',
    '/incidents',
    '/notifications',
    '/settings',
    '/reports',
    '/dependencies',
    '/check',
    '/demo-guide',
    '/guide',
  ]) {
    await page.goto(path);
    await expect(page.locator('main h1')).toBeVisible();
    await expect(page.locator('main h1')).toBeFocused();
    const result = await new AxeBuilder({ page })
      .withTags(['wcag2a', 'wcag2aa', 'wcag21aa'])
      .analyze();
    expect(
      result.violations,
      JSON.stringify(
        result.violations.map((v) => ({ id: v.id, nodes: v.nodes.map((n) => n.target) })),
      ),
    ).toEqual([]);
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(
      page.viewportSize()!.width,
    );
  }
  if (info.project.name === 'mobile') {
    const opener = page.getByRole('button', { name: 'Abrir navegação' });
    await opener.click();
    await expect(
      page
        .getByRole('complementary', { name: 'Navegação principal' })
        .getByRole('button', { name: 'Fechar navegação' }),
    ).toBeFocused();
    await page.keyboard.press('Shift+Tab');
    await expect(page.getByRole('button', { name: 'Sair da conta' })).toBeFocused();
    await page.keyboard.press('Tab');
    await expect(
      page
        .getByRole('complementary', { name: 'Navegação principal' })
        .getByRole('button', { name: 'Fechar navegação' }),
    ).toBeFocused();
    await page.keyboard.press('Escape');
    await expect(opener).toBeFocused();
    expect(await page.locator('.app-main').evaluate((el) => (el as HTMLElement).inert)).toBe(false);
  }
});
