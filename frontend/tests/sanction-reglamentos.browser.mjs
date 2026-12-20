import assert from 'node:assert/strict';
import {test,before,after} from 'node:test';
const {chromium}=await import(process.env.PLAYWRIGHT_MODULE||'playwright');
const base=process.env.UI_TEST_URL||'http://localhost:5174';
let browser;
before(async()=>{browser=await chromium.launch({headless:true,executablePath:process.env.UI_TEST_BROWSER})});
after(async()=>{await browser?.close()});

const textarea=(page,screen)=>page.getByRole('textbox',{name:screen==='review'?/Comentario de revisión/:/Descripción \/ fundamento/});

for(const screen of ['incident','review']){
  test(`${screen}: la opción muestra solo el nombre, busca por descripción sin tildes y copia la descripción al texto`,async()=>{
    const page=await browser.newPage();
    try{
      await page.goto(`${base}/tests/fixtures/sanction-reglamentos.html?screen=${screen}`);
      const select=page.getByRole('combobox',{name:'Reglamento infringido',exact:true});
      await select.click();
      await page.getByPlaceholder('Buscar por nombre o descripción…').fill('AUTORIZACION');
      const option=page.getByRole('option',{name:'Asistencia',exact:true});
      await option.waitFor();
      assert.equal(await page.getByRole('listbox',{name:'Reglamento infringido',exact:true}).getByRole('option').count(),1);
      await option.click();
      const text=await textarea(page,screen).inputValue();
      assert.ok(text.includes('Ausentarse del turno sin autorización'),'Copia la descripción del reglamento');
      if(screen==='incident')assert.ok(text.startsWith('Fundamento de prueba'),'Conserva lo ya escrito');
      await page.getByRole('button',{name:screen==='review'?'Aprobar':'Finalizar',exact:true}).click();
      await page.waitForFunction(()=>!!document.querySelector('[data-testid="saved"]')?.textContent);
      const saved=JSON.parse(await page.getByTestId('saved').textContent());
      if(screen==='review'){assert.equal(saved.reglamentoId,101);assert.equal(saved.comment,'Ausentarse del turno sin autorización')}
      else{assert.equal(saved.sanctionReglamentoId,'101');assert.equal(saved.sanctionDescription,'Fundamento de prueba\nAusentarse del turno sin autorización')}
    }finally{await page.close()}
  });

  test(`${screen}: sin nombre cae a la descripción y al cambiar de reglamento suma sin borrar ni duplicar`,async()=>{
    const page=await browser.newPage({viewport:{width:390,height:844}});
    try{
      await page.goto(`${base}/tests/fixtures/sanction-reglamentos.html?screen=${screen}`);
      const select=page.getByRole('combobox',{name:'Reglamento infringido',exact:true});
      await select.click();
      await page.getByRole('option',{name:'Omitir el relevo asignado',exact:true}).waitFor();
      assert.equal(await page.getByRole('option',{name:'Sin descripción',exact:true}).count(),1);
      assert.equal(await page.getByRole('option',{name:'Reglamento #404',exact:true}).count(),1);
      const search=page.getByPlaceholder('Buscar por nombre o descripción…');
      await search.fill('Descripción extensa');
      const longOption=page.getByRole('listbox',{name:'Reglamento infringido',exact:true}).getByRole('option');
      await longOption.waitFor();
      assert.equal(await longOption.count(),1);
      assert.equal(await longOption.textContent(),'Protección');
      await longOption.click();
      assert.equal(await select.getAttribute('title'),'Protección');
      const first=await textarea(page,screen).inputValue();
      assert.ok(first.includes('Descripción extensa'),'Copia la descripción aunque no se muestre en la opción');
      await select.click();
      await page.getByRole('option',{name:'Omitir el relevo asignado',exact:true}).click();
      const second=await textarea(page,screen).inputValue();
      assert.ok(second.startsWith(first.trimEnd()),'No borra lo anterior al cambiar de reglamento');
      assert.ok(second.includes('Omitir el relevo asignado'),'Suma la descripción del nuevo reglamento');
      await select.click();
      await page.getByRole('option',{name:'Omitir el relevo asignado',exact:true}).click();
      assert.equal(await textarea(page,screen).inputValue(),second,'Reelegir el mismo reglamento no duplica el texto');
    }finally{await page.close()}
  });
}
