import assert from 'node:assert/strict';
import {test,before,after} from 'node:test';
const {chromium}=await import(process.env.PLAYWRIGHT_MODULE||'playwright');
const base=process.env.UI_TEST_URL||'http://localhost:5174';
let browser;
before(async()=>{browser=await chromium.launch({headless:true,executablePath:process.env.UI_TEST_BROWSER});});
after(async()=>{await browser?.close();});
async function fixture(run,options={}){
  const page=await browser.newPage(options);
  try{await page.goto(`${base}/tests/fixtures/selection.html`);await run(page);}finally{await page.close();}
}
async function activeText(page){
  return page.getByRole('combobox',{name:'Buscar en ciudad',exact:true}).evaluate(input=>{
    const option=document.getElementById(input.getAttribute('aria-activedescendant'));
    return option?.textContent;
  });
}

test('flechas omiten deshabilitadas; Inicio/Fin; Enter selecciona una sola vez y devuelve foco',()=>fixture(async page=>{
  await page.getByRole('combobox',{name:'Ciudad',exact:true}).press('ArrowDown');
  assert.equal(await activeText(page),'Guayaquil');
  await page.keyboard.press('ArrowDown');
  assert.equal(await activeText(page),'Quito');
  await page.keyboard.press('End');
  assert.equal(await activeText(page),'Sángolquí');
  await page.keyboard.press('Home');
  assert.equal(await activeText(page),'Guayaquil');
  await page.keyboard.press('ArrowDown');
  await page.keyboard.press('Enter');
  assert.equal(await page.getByLabel('Selección',{exact:true}).textContent(),'qui');
  assert.equal(await page.getByLabel('Eventos',{exact:true}).textContent(),'1');
  assert.equal(await page.getByRole('combobox',{name:'Ciudad',exact:true}).evaluate(node=>node===document.activeElement),true);
  await page.keyboard.press('ArrowDown');
  assert.equal(await activeText(page),'Quito');
}));

test('búsqueda sin tildes, anuncios, vacío y Escape sin cambiar el valor',()=>fixture(async page=>{
  await page.getByRole('combobox',{name:'Ciudad',exact:true}).click();
  const search=page.getByRole('combobox',{name:'Buscar en ciudad',exact:true});
  await search.fill('sangolqui');
  assert.equal(await page.getByRole('listbox').getByRole('option').count(),1);
  assert.equal(await page.locator('.cj-combobox__status').textContent(),'1 resultado.');
  assert.equal(await activeText(page),'Sángolquí');
  await search.fill('sin coincidencias');
  assert.equal(await page.locator('.cj-combobox__status').textContent(),'0 resultados.');
  assert.equal(await search.getAttribute('aria-activedescendant'),null);
  await page.keyboard.press('Enter');
  assert.equal(await page.getByLabel('Eventos',{exact:true}).textContent(),'0');
  await page.keyboard.press('Escape');
  assert.equal(await page.getByRole('listbox').count(),0);
  assert.equal(await page.getByLabel('Selección',{exact:true}).textContent(),'');
}));

test('ratón selecciona; Tab sale y cierra; los cambios de opciones no dejan referencias ARIA inválidas',()=>fixture(async page=>{
  await page.getByRole('combobox',{name:'Ciudad',exact:true}).click();
  await page.getByRole('button',{name:'Ciudad',exact:true}).click();
  assert.equal(await page.getByRole('listbox').count(),0);
  await page.getByRole('combobox',{name:'Ciudad',exact:true}).click();
  await page.keyboard.press('Shift+Tab');
  assert.equal(await page.getByRole('listbox').count(),0);
  await page.getByRole('combobox',{name:'Ciudad',exact:true}).click();
  await page.getByRole('option',{name:'Quito',exact:true}).click();
  assert.equal(await page.getByLabel('Selección',{exact:true}).textContent(),'qui');
  await page.getByRole('combobox',{name:'Ciudad',exact:true}).click();
  await page.keyboard.press('Tab');
  assert.equal(await page.getByRole('listbox').count(),0);
  assert.equal(await page.getByRole('button',{name:'Cambiar opciones'}).evaluate(node=>node===document.activeElement),true);
  await page.getByRole('button',{name:'Cambiar opciones'}).click();
  await page.getByRole('combobox',{name:'Ciudad',exact:true}).press('ArrowUp');
  assert.equal(await activeText(page),'Nueva opción');
  await page.keyboard.press('Enter');
  assert.equal(await page.getByLabel('Selección',{exact:true}).textContent(),'new');
}));

test('sin opciones habilitadas no hay selección; control deshabilitado no abre',()=>fixture(async page=>{
  await page.getByRole('button',{name:'Deshabilitar opciones'}).click();
  await page.getByRole('combobox',{name:'Ciudad',exact:true}).click();
  assert.equal(await page.getByRole('combobox',{name:'Buscar en ciudad',exact:true}).getAttribute('aria-activedescendant'),null);
  await page.keyboard.press('ArrowDown');await page.keyboard.press('Enter');
  assert.equal(await page.getByLabel('Eventos',{exact:true}).textContent(),'0');
  await page.keyboard.press('Escape');
  await page.getByRole('button',{name:'Alternar control'}).click();
  assert.equal(await page.getByRole('combobox',{name:'Ciudad',exact:true}).isEnabled(),false);
}));

for(const width of [1440,390,320])test(`Select nativo ${width}px conserva valores, disabled y dependencias`,()=>fixture(async page=>{
  const status=page.getByRole('combobox',{name:'Estado',exact:true});
  assert.equal(await status.evaluate(node=>node.tagName),'SELECT');
  await status.selectOption('ACTIVE');
  assert.equal(await page.getByLabel('Estado seleccionado',{exact:true}).textContent(),'ACTIVE');
  assert.equal(await status.locator('option[value="INACTIVE"]').isEnabled(),false);
  const dependent=page.getByRole('combobox',{name:'Estado dependiente',exact:true});
  assert.equal(await dependent.isEnabled(),false);
  await page.getByRole('combobox',{name:'Compañía',exact:true}).selectOption('A');
  assert.equal(await dependent.isEnabled(),true);
  assert.equal(await status.inputValue(),'');
},{viewport:{width,height:900},colorScheme:width===320?'dark':'light'}));
