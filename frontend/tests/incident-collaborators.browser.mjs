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

test('programada usa la consulta exclusiva y muestra el turno futuro con fecha, hora y Puesto',()=>fixture('type=programada',async page=>{
  assert.equal(await page.locator('html').getAttribute('data-collaborator-source'),'programmed');
  const list=selection(page);
  assert.equal(await list.getByRole('radio').count(),3);
  const ana=list.getByRole('radio',{name:/Ana Persona/});
  const description=await list.innerText();
  assert.match(description,/Turno próximo \(futuro\)/);
  assert.match(description,/15\/12\/2026/);
  assert.match(description,/10:00/);
  assert.match(description,/Garita futura/);
  assert.doesNotMatch(description,/Turno publicado|Turno en curso|Actividad confirmada/);
  await ana.check();
  await page.getByRole('combobox',{name:'Incidente',exact:true}).selectOption('general');
  await page.waitForFunction(()=>document.documentElement.dataset.collaboratorSource==='shared');
  await page.getByRole('combobox',{name:'Incidente',exact:true}).selectOption('efectiva');
  await page.waitForFunction(()=>document.documentElement.dataset.collaboratorSource==='effective');
  await list.getByText(/Asignación efectiva en curso/).first().waitFor();
}));

test('programada sin turnos futuros muestra vacío y no reutiliza colaboradores históricos',async()=>{
  const page=await browser.newPage();
  try{
    await page.goto(`${base}/tests/fixtures/incident-collaborators.html?type=programada&empty=1`);
    await selection(page).getByText('No hay colaboradores asignados a turnos futuros publicados en este Punto durante los próximos 14 días.',{exact:true}).waitFor();
    assert.equal(await page.locator('html').getAttribute('data-collaborator-source'),'programmed');
    assert.equal(await selection(page).getByRole('radio').count(),0);
  }finally{await page.close()}
});

test('programada impide finalizar un borrador cuyo colaborador ya no tiene turnos futuros publicados',async()=>{
  const page=await browser.newPage();
  try{
    await page.goto(`${base}/tests/fixtures/incident-collaborators.html?type=programada&empty=1&selected=A`);
    await selection(page).getByText('No hay colaboradores asignados a turnos futuros publicados en este Punto durante los próximos 14 días.',{exact:true}).waitFor();
    await page.getByRole('button',{name:'Finalizar',exact:true}).click();
    await page.locator('.csl-incident-error').getByText('Seleccione un colaborador con un turno futuro publicado en los próximos 14 días.',{exact:true}).waitFor();
    assert.equal(await page.getByTestId('saved').textContent(),'');
  }finally{await page.close()}
});
