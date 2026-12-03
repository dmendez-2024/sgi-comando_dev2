import assert from 'node:assert/strict';
import {test,before,after} from 'node:test';
const {chromium}=await import(process.env.PLAYWRIGHT_MODULE||'playwright');
const base=process.env.UI_TEST_URL||'http://localhost:5174';
let browser;
before(async()=>{browser=await chromium.launch({headless:true,executablePath:process.env.UI_TEST_BROWSER})});
after(async()=>{await browser?.close()});
const selection=page=>page.locator('.csl-collaborator-list');
const saved=async page=>JSON.parse(await page.getByTestId('saved').textContent());
async function fixture(query,run){
  const page=await browser.newPage();
  try{
    await page.goto(`${base}/tests/fixtures/incident-collaborators.html?${query}`);
    await selection(page).getByText('Ana Persona',{exact:true}).waitFor();
    await page.waitForFunction(()=>!document.querySelector('select[aria-label="Incidente"]')?.disabled);
    await run(page);
  }finally{await page.close()}
}

test('sin cobertura se conservan las casillas múltiples y se guardan dos colaboradores',()=>fixture('type=general',async page=>{
  assert.equal(await selection(page).getByRole('radio').count(),0);
  await selection(page).getByRole('checkbox',{name:/Ana Persona/}).check();
  await selection(page).getByRole('checkbox',{name:/Bruno Persona/}).check();
  await page.getByRole('button',{name:'Finalizar',exact:true}).click();
  await page.waitForFunction(()=>!!document.querySelector('[data-testid="saved"]')?.textContent);
  assert.deepEqual((await saved(page)).collaboratorIds,['A','B']);
  assert.deepEqual((await saved(page)).collaboratorNames,['Ana Persona','Bruno Persona']);
}));

for(const type of ['programada','efectiva'])test(`${type}: un solo colaborador incluso sin sanción, con cambio por teclado`,()=>fixture(`type=${type}`,async page=>{
  assert.equal(await selection(page).getByRole('checkbox').count(),0);
  await selection(page).getByRole('radio',{name:/Ana Persona/}).check();
  await selection(page).getByRole('radio',{name:/Bruno Persona/}).check();
  assert.equal(await selection(page).locator('input:checked').count(),1);
  await selection(page).getByRole('radio',{name:/Bruno Persona/}).press('ArrowDown');
  assert.equal(await selection(page).getByRole('radio',{name:/Carla Persona/}).isChecked(),true);
  if(type==='programada')await page.getByRole('combobox',{name:'Turno a cubrir',exact:true}).selectOption('shift');
  await page.getByRole('button',{name:/Reemplazante Rosa/}).click();
  if(process.env.UI_TEST_SCREENSHOT&&type==='programada')await selection(page).locator('..').screenshot({path:process.env.UI_TEST_SCREENSHOT});
  await page.getByRole('button',{name:'Finalizar',exact:true}).click();
  await page.waitForFunction(()=>!!document.querySelector('[data-testid="saved"]')?.textContent);
  const result=await saved(page);
  assert.deepEqual(result.collaboratorIds,['C']);assert.deepEqual(result.collaboratorNames,['Carla Persona']);
  assert.equal(result.replacementEmployeeId,'R');assert.equal(result.sanction,false);
}));

test('cambiar de múltiple a cobertura no elige al primero y exige decidir antes de guardar',()=>fixture('type=general',async page=>{
  await selection(page).getByRole('checkbox',{name:/Ana Persona/}).check();
  await selection(page).getByRole('checkbox',{name:/Bruno Persona/}).check();
  const incident=page.getByRole('combobox',{name:'Incidente',exact:true});
  await incident.selectOption('programada');
  assert.equal(await selection(page).locator('input:checked').count(),0);
  await page.getByRole('button',{name:'Guardar borrador',exact:true}).click();
  assert.equal(await page.getByTestId('saved').textContent(),'');
  assert.equal(await selection(page).getByText('Seleccione un solo colaborador para Cobertura / Reasignación.',{exact:true}).isVisible(),true);
  await incident.selectOption('general');
  assert.equal(await selection(page).locator('input:checked').count(),2,'No se borró una selección sin decisión del usuario');
  await incident.selectOption('efectiva');
  await selection(page).getByRole('radio',{name:/Bruno Persona/}).check();
  await page.getByRole('button',{name:'Guardar borrador',exact:true}).click();
  await page.waitForFunction(()=>!!document.querySelector('[data-testid="saved"]')?.textContent);
  assert.deepEqual((await saved(page)).collaboratorIds,['B']);
  assert.equal(await page.locator('.csl-incident-error').count(),0);
}));

test('un borrador anterior con varios colaboradores exige elegir uno y luego permite volver a múltiple',()=>fixture('type=programada&selected=A,B',async page=>{
  assert.equal(await selection(page).locator('input:checked').count(),0);
  await page.getByRole('button',{name:'Finalizar',exact:true}).click();
  assert.equal(await page.getByTestId('saved').textContent(),'');
  await selection(page).getByRole('radio',{name:/Carla Persona/}).check();
  await page.getByRole('combobox',{name:'Incidente',exact:true}).selectOption('general');
  await selection(page).getByRole('checkbox',{name:/Ana Persona/}).check();
  await page.getByRole('button',{name:'Guardar borrador',exact:true}).click();
  await page.waitForFunction(()=>!!document.querySelector('[data-testid="saved"]')?.textContent);
  assert.deepEqual((await saved(page)).collaboratorIds,['C','A']);
  assert.deepEqual((await saved(page)).collaboratorNames,['Carla Persona','Ana Persona']);
}));
