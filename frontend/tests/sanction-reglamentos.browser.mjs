import assert from 'node:assert/strict';
import {test,before,after} from 'node:test';
const {chromium}=await import(process.env.PLAYWRIGHT_MODULE||'playwright');
const base=process.env.UI_TEST_URL||'http://localhost:5174';
let browser;
before(async()=>{browser=await chromium.launch({headless:true,executablePath:process.env.UI_TEST_BROWSER})});
after(async()=>{await browser?.close()});

for(const screen of ['incident','review']){
  test(`${screen}: busca por descripción sin tildes y conserva el ID al guardar`,async()=>{
    const page=await browser.newPage();
    try{
      await page.goto(`${base}/tests/fixtures/sanction-reglamentos.html?screen=${screen}`);
      const select=page.getByRole('combobox',{name:'Reglamento infringido',exact:true});
      await select.click();
      await page.getByPlaceholder('Buscar por nombre o descripción…').fill('AUTORIZACION');
      const option=page.getByRole('option',{name:'Asistencia · Ausentarse del turno sin autorización · Media (5%)',exact:true});
      await option.waitFor();
      assert.equal(await page.getByRole('listbox',{name:'Reglamento infringido',exact:true}).getByRole('option').count(),1);
      await option.click();
      await page.getByRole('button',{name:screen==='review'?'Aprobar':'Finalizar',exact:true}).click();
      await page.waitForFunction(()=>!!document.querySelector('[data-testid="saved"]')?.textContent);
      const saved=JSON.parse(await page.getByTestId('saved').textContent());
      if(screen==='review')assert.equal(saved.reglamentoId,101);
      else assert.equal(saved.sanctionReglamentoId,'101');
    }finally{await page.close()}
  });

  test(`${screen}: omite campos vacíos y muestra completa una descripción larga`,async()=>{
    const page=await browser.newPage({viewport:{width:390,height:844}});
    try{
      await page.goto(`${base}/tests/fixtures/sanction-reglamentos.html?screen=${screen}`);
      await page.getByRole('combobox',{name:'Reglamento infringido',exact:true}).click();
      await page.getByRole('option',{name:'Omitir el relevo asignado · Grave',exact:true}).waitFor();
      assert.equal(await page.getByRole('option',{name:'Sin descripción · (0%)',exact:true}).count(),1);
      assert.equal(await page.getByRole('option',{name:'Reglamento #404 · Leve',exact:true}).count(),1);
      const search=page.getByPlaceholder('Buscar por nombre o descripción…');
      await search.fill('Descripción extensa');
      const longOption=page.getByRole('listbox',{name:'Reglamento infringido',exact:true}).getByRole('option');
      await longOption.waitFor();
      const size=await longOption.locator('span').first().evaluate(el=>({width:el.clientWidth,scrollWidth:el.scrollWidth,height:el.clientHeight,scrollHeight:el.scrollHeight}));
      assert.ok(size.scrollWidth<=size.width+1,'El texto se ajusta al ancho');
      assert.ok(size.scrollHeight<=size.height+1,'La descripción no queda recortada');
      await longOption.click();
      assert.match(await page.getByRole('combobox',{name:'Reglamento infringido',exact:true}).getAttribute('title'),/Descripción extensa/);
    }finally{await page.close()}
  });
}
