import assert from 'node:assert/strict';
import {test,before,after} from 'node:test';
const {chromium}=await import(process.env.PLAYWRIGHT_MODULE||'playwright');
const base=process.env.UI_TEST_URL||'http://localhost:5174';
let browser;
before(async()=>{browser=await chromium.launch({headless:true,executablePath:process.env.UI_TEST_BROWSER});});
after(async()=>{await browser?.close();});
for(const width of [320,390,768])test(`diálogos ${width}px: foco, Tab circular, capa superior, borrador y retorno`,async()=>{
  const page=await browser.newPage({viewport:{width,height:900}});
  try{
    await page.goto(base+'/tests/fixtures/dialog-surfaces.html');
    await page.getByRole('button',{name:'Abrir ficha de prueba',exact:true}).click();
    const parent=page.locator('[role="dialog"][aria-label="Ficha de prueba"]');
    assert.equal(await parent.evaluate(e=>e.contains(document.activeElement)),true);
    await page.getByRole('textbox',{name:'Comentario',exact:true}).fill('Borrador conservado');
    await page.getByRole('button',{name:'Abrir confirmación',exact:true}).click();
    const top=page.getByRole('dialog',{name:'Confirmar envío de transferencia',exact:true});
    assert.equal(await top.evaluate(e=>e.contains(document.activeElement)),true);
    assert.equal(await parent.evaluate(e=>Boolean(e.closest('[inert]'))),true);
    await top.press('Tab');await page.getByRole('button',{name:'Volver',exact:true}).press('Shift+Tab');
    assert.equal(await page.evaluate(()=>document.activeElement.textContent.trim()),'Sí, enviar transferencia');
    await page.keyboard.press('Escape');await top.waitFor({state:'detached'});
    assert.equal(await page.evaluate(()=>document.activeElement.textContent.trim()),'Abrir confirmación');
    assert.equal(await page.getByRole('textbox',{name:'Comentario',exact:true}).inputValue(),'Borrador conservado');
    await page.getByRole('button',{name:'Cerrar ficha',exact:true}).click();
    assert.equal(await page.evaluate(()=>document.activeElement.textContent.trim()),'Abrir ficha de prueba');
    assert.equal(await page.locator('[inert]').count(),0);
    assert.equal(await page.evaluate(()=>document.body.style.overflow),'');
  }finally{await page.close();}
});
test('confirmación ocupada: Escape conserva ambas capas y no envía operaciones',async()=>{
  const page=await browser.newPage();
  try{
    await page.goto(base+'/tests/fixtures/dialog-surfaces.html');
    await page.getByRole('button',{name:'Abrir ficha de prueba',exact:true}).click();
    await page.getByRole('button',{name:'Abrir confirmación ocupada',exact:true}).click();
    const top=page.getByRole('dialog',{name:'Confirmar envío de transferencia',exact:true});
    await top.press('Escape');assert.equal(await top.isVisible(),true);
    assert.equal(await page.getByRole('button',{name:'Volver',exact:true}).isDisabled(),true);
  }finally{await page.close();}
});
