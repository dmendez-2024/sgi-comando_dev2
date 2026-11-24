// Requiere Vite activo y Playwright instalado (o PLAYWRIGHT_MODULE apuntando al módulo disponible).
import assert from 'node:assert/strict';
import {test, before, after} from 'node:test';
const {chromium}=await import(process.env.PLAYWRIGHT_MODULE || 'playwright');
const base=process.env.UI_TEST_URL || 'http://localhost:5174';
let browser;
before(async()=>{browser=await chromium.launch({headless:true,executablePath:process.env.UI_TEST_BROWSER});});
after(async()=>{await browser?.close();});

async function fixture(run) {
  const page=await browser.newPage();
  try {
    await page.goto(`${base}/tests/fixtures/focus.html`);
    await page.getByRole('button',{name:'Abrir detalle',exact:true}).click();
    await page.getByRole('heading',{name:'Detalle de prueba'}).waitFor();
    await run(page);
  } finally {await page.close();}
}
async function focused(page, selector) {
  assert.equal(await page.locator(selector).evaluate(node=>node===document.activeElement),true);
}

test('panel: foco inicial, Tab circular, fondo inerte y retorno al cerrar',()=>fixture(async page=>{
  await focused(page,'h3');
  assert.equal(await page.getByRole('button',{name:'Acción de fondo',includeHidden:true}).evaluate(node=>Boolean(node.closest('[inert]'))),true);
  await page.keyboard.press('Shift+Tab');
  await focused(page,'button:has-text("Ver foto")');
  await page.keyboard.press('Tab');
  await focused(page,'button[aria-label="Cerrar detalle"]');
  await page.keyboard.press('Escape');
  await focused(page,'button:has-text("Abrir detalle")');
  assert.equal(await page.locator('[inert]').count(),0);
  assert.equal(await page.evaluate(()=>document.body.style.overflow),'');
}));

test('Escape cierra el selector antes del panel y devuelve el foco',()=>fixture(async page=>{
  await page.getByRole('combobox').click();
  await page.keyboard.press('Escape');
  assert.equal(await page.getByRole('listbox').count(),0);
  await focused(page,'[role="combobox"]');
  assert.equal(await page.getByRole('dialog').count(),1);
}));

test('descartar: Cancelar conserva el borrador; confirmar cierra ambas capas y restaura foco',()=>fixture(async page=>{
  await page.getByRole('textbox',{name:'Comentario'}).fill('Cambios sin guardar');
  await page.keyboard.press('Escape');
  await page.getByRole('alertdialog').waitFor();
  await focused(page,'button:has-text("Cancelar")');
  await page.keyboard.press('Escape');
  assert.equal(await page.getByRole('alertdialog').count(),0);
  assert.equal(await page.getByRole('textbox',{name:'Comentario'}).inputValue(),'Cambios sin guardar');
  await page.keyboard.press('Escape');
  await page.getByRole('button',{name:'Descartar cambios',exact:true}).click();
  await page.getByRole('dialog').waitFor({state:'detached'});
  await focused(page,'button:has-text("Abrir detalle")');
  assert.equal(await page.locator('[inert]').count(),0);
}));

test('visor sobre panel: accesible, Escape cierra solo la foto y mantiene aislamiento',()=>fixture(async page=>{
  await page.getByRole('button',{name:'Ver foto',exact:true}).click();
  await focused(page,'button[aria-label="Cerrar visor"]');
  assert.equal(await page.locator('.img-carousel').evaluate(node=>Boolean(node.closest('[inert]'))),false);
  await page.keyboard.press('Escape');
  await focused(page,'button:has-text("Ver foto")');
  assert.equal(await page.getByRole('dialog').count(),1);
  assert.equal(await page.evaluate(()=>document.body.style.overflow),'hidden');
}));

for (const width of [390,320]) test(`menú móvil ${width}px: foco circular, Escape y navegación al título; salto al contenido`,async()=>{
  const page=await browser.newPage({viewport:{width,height:844},colorScheme:width===320?'dark':'light'});
  try {
    await page.route('**/api/**',async route=>{
      const path=new URL(route.request().url()).pathname;
      const data=path.endsWith('/ident-config')?{enabled:false}:path==='/api/features'?{uatTools:false}:path==='/api/context'?{country:'Ecuador',territoryCatalogSource:'CORE'}:path.includes('notifications')?{total:0,items:[]}:[];
      await route.fulfill({json:data});
    });
    await page.goto(base);
    await page.getByRole('button',{name:'Abrir menú',exact:true}).click();
    await focused(page,'.cj-mobile-nav-close');
    await page.keyboard.press('Shift+Tab');
    await focused(page,'#cj-navigation button[aria-label="Configuración"]');
    await page.keyboard.press('Tab');
    await focused(page,'.cj-mobile-nav-close');
    await page.keyboard.press('Escape');
    await focused(page,'.mobile-nav-toggle');
    assert.equal(await page.locator('#cj-navigation').evaluate(node=>node.inert),true);
    await page.getByRole('button',{name:'Abrir menú',exact:true}).click();
    await page.getByRole('button',{name:'Novedades',exact:true}).click();
    await page.waitForFunction(()=>document.activeElement?.id==='cj-page-title');
    assert.equal(await page.locator('main').evaluate(node=>Boolean(node.closest('[inert]'))),false);
    await page.getByRole('link',{name:'Saltar al contenido'}).focus();
    await page.keyboard.press('Enter');
    await focused(page,'#contenido');
    await page.getByRole('button',{name:'Abrir menú',exact:true}).click();
    await page.setViewportSize({width:1440,height:900});
    await page.waitForFunction(()=>document.querySelector('.mobile-nav-toggle')?.getAttribute('aria-expanded')==='false');
    assert.equal(await page.locator('[inert]').count(),0);
  } finally {await page.close();}
});
