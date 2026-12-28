import assert from 'node:assert/strict';
import {test,before,after} from 'node:test';
const {chromium}=await import(process.env.PLAYWRIGHT_MODULE||'playwright');
const base=process.env.UI_TEST_URL||'http://localhost:5174';
let browser;
before(async()=>{browser=await chromium.launch({headless:true,executablePath:process.env.UI_TEST_BROWSER})});
after(async()=>{await browser?.close()});
const selection=page=>page.locator('.csl-collaborator-list');
const saved=async page=>JSON.parse(await page.getByTestId('saved').textContent());
/** Guardados y fotos enviados, en orden, cuando termina el último guardado. */
const sent=async page=>{await page.waitForFunction(()=>!!document.querySelector('[data-testid="calls"]')?.textContent);return JSON.parse(await page.getByTestId('calls').textContent())};
/** Incidente que se reabre con su Puesto de Coordinación. */
async function opened(query,run){
  const page=await browser.newPage();
  try{
    await page.goto(`${base}/tests/fixtures/incident-collaborators.html?${query}`);
    await selection(page).getByText('Sara Supervisora',{exact:true}).waitFor();
    await page.waitForFunction(()=>!document.querySelector('select[aria-label="Incidente"]')?.disabled);
    await run(page);
  }finally{await page.close()}
}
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

const pick=(page,name)=>page.getByRole('combobox',{name,exact:true});
/** Cliente, Punto y Puesto son listas con buscador. */
const choose=async(page,name,option)=>{await pick(page,name).click();await page.getByRole('listbox',{name,exact:true}).getByRole('option',{name:option,exact:true}).click()};
const chooseCoordination=async(page,post)=>{
  await choose(page,'Cliente','Coordinación');
  await choose(page,'Punto','Compañía · Puestos de Coordinación');
  await choose(page,'Puesto',post);
};

test('Coordinación: reasigna a un supervisor sin mandar Cliente, Punto ni Puesto de cliente',()=>fixture('type=efectiva&coordination',async page=>{
  await pick(page,'Cliente').click();
  assert.deepEqual((await page.getByRole('listbox',{name:'Cliente',exact:true}).getByRole('option').allTextContents()).slice(1),['Coordinación','Cliente']);
  await page.keyboard.press('Escape');
  await chooseCoordination(page,'SUP-1 - Supervisión Norte · Supervisión');
  await selection(page).getByRole('radio',{name:/Sara Supervisora/}).check();
  assert.equal(await page.locator('html').getAttribute('data-collaborator-source'),'coordination-effective-sup');
  assert.equal(await page.getByText('Supervisores Disponibles para Reasignación',{exact:true}).isVisible(),true);
  await page.locator('.csl-sanction-section').getByRole('radio',{name:'No',exact:true}).check();
  await page.getByRole('button',{name:/Supervisor Libre/}).click();
  await page.getByRole('button',{name:'Finalizar',exact:true}).click();
  await page.waitForFunction(()=>!!document.querySelector('[data-testid="saved"]')?.textContent);
  const result=await saved(page);
  assert.deepEqual([result.coordinationPostId,result.clientId,result.pointId,result.postId],['sup','','','']);
  assert.deepEqual([result.client,result.point,result.post],['Coordinación','Puestos de Coordinación','Supervisión Norte']);
  assert.deepEqual([result.collaboratorIds,result.replacementEmployeeId,result.sanction],[['S'],'R2',false]);
  assert.match(await pick(page,'Puesto').textContent(),/SUP-1 - Supervisión Norte/,'Después de guardar se sigue viendo el Puesto');
}));

test('Coordinación: la efectiva propone la sanción y la guarda; solo cambia el lugar',()=>fixture('type=efectiva&coordination&sanction',async page=>{
  const sanction=page.locator('.csl-sanction-section');
  await choose(page,'Cliente','Coordinación');
  assert.equal(await sanction.getByRole('radio',{name:'Sí',exact:true}).isChecked(),true,'Conserva la decisión que había');
  await page.getByRole('button',{name:'Guardar borrador',exact:true}).click();
  assert.equal(await page.getByText('Seleccione el Puesto de Coordinación.',{exact:true}).isVisible(),true);
  assert.equal(await page.getByTestId('saved').textContent(),'');
  await choose(page,'Punto','Compañía · Puestos de Coordinación');
  await choose(page,'Puesto','SUP-1 - Supervisión Norte · Supervisión');
  await selection(page).getByRole('radio',{name:/Sara Supervisora/}).check();
  await page.getByRole('button',{name:/Supervisor Libre/}).click();
  await sanction.getByRole('radio',{name:'Leve',exact:true}).click();
  await sanction.getByRole('textbox',{name:/Descripción/}).fill('No asistió a su turno');
  await page.getByRole('button',{name:'Finalizar',exact:true}).click();
  await page.waitForFunction(()=>!!document.querySelector('[data-testid="saved"]')?.textContent);
  const result=await saved(page);
  assert.deepEqual([result.coordinationPostId,result.pointId,result.collaboratorIds,result.sanction,result.sanctionSeverity,result.sanctionDescription],
    ['sup','',['S'],true,'LOW','No asistió a su turno']);
}));

test('Coordinación: la programada empieza en «No», la efectiva en «Sí» Grave, y al volver al cliente se repone la decisión',()=>fixture('type=programada&coordination&sanction',async page=>{
  const sanction=page.locator('.csl-sanction-section'),checked=name=>sanction.getByRole('radio',{name,exact:true}).isChecked();
  assert.equal(await checked('Sí'),true);
  await chooseCoordination(page,'SUP-1 - Supervisión Norte · Supervisión');
  assert.equal(await checked('No'),true);
  await pick(page,'Incidente').selectOption('efectiva');
  assert.deepEqual([await checked('Sí'),await checked('Grave')],[true,true]);
  await pick(page,'Incidente').selectOption('programada');
  assert.equal(await checked('No'),true);
  await choose(page,'Cliente','Cliente');
  assert.equal(await checked('Sí'),true);
}));

test('Coordinación: al sancionar un incidente ya finalizado, la sanción sale después de subir su foto',()=>opened('type=efectiva&coordination&finalized',async page=>{
  const sanction=page.locator('.csl-sanction-section');
  await sanction.getByRole('radio',{name:'Sí',exact:true}).check();
  await sanction.getByRole('radio',{name:'Leve',exact:true}).click();
  await sanction.getByRole('textbox',{name:/Descripción/}).fill('No asistió a su turno');
  await sanction.locator('input[type=file]').setInputFiles({name:'foto.png',mimeType:'image/png',buffer:Buffer.from([137,80,78,71])});
  await page.getByRole('button',{name:/Supervisor Libre/}).click();
  await page.getByRole('button',{name:/finaliza/i}).last().click();
  assert.deepEqual(await sent(page),[{foto:'sanction'},{status:'FINALIZED',sanction:true,replacementEmployeeId:'R2',fotos:1}]);
}));

test('Coordinación: reabierto y cambiado a programada se guarda con su foto, y no puede volver a borrador',()=>opened('type=efectiva&coordination&finalized',async page=>{
  assert.equal(await page.getByRole('button',{name:'Guardar borrador',exact:true}).isDisabled(),true);
  await pick(page,'Incidente').selectOption('programada');
  await selection(page).getByRole('radio',{name:/Sara Supervisora/}).check();
  await pick(page,'Turno a cubrir').selectOption('shift');
  await page.getByRole('button',{name:/Supervisor Libre/}).click();
  await page.locator('.csl-resolution-section input[type=file]').setInputFiles({name:'foto.png',mimeType:'image/png',buffer:Buffer.from([137,80,78,71])});
  await page.getByRole('button',{name:/finaliza/i}).last().click();
  assert.deepEqual(await sent(page),[{foto:'resolution'},{status:'FINALIZED',sanction:false,replacementEmployeeId:'R2',fotos:0}]);
}));

test('Coordinación: una sanción ya registrada no cambia al probar otro tipo de incidente',()=>opened('type=efectiva&coordination&finalized&registered&sanction',async page=>{
  const yes=page.locator('.csl-sanction-section').getByRole('radio',{name:'Sí',exact:true});
  for(const type of ['programada','efectiva']){await pick(page,'Incidente').selectOption(type);assert.equal(await yes.isChecked(),true,type);}
}));

test('Coordinación no se ofrece en el incidente del caso de un cliente',()=>fixture('type=efectiva&coordination&case',async page=>{
  await pick(page,'Cliente').click();
  assert.deepEqual((await page.getByRole('listbox',{name:'Cliente',exact:true}).getByRole('option').allTextContents()).slice(1),['Cliente']);
}));

test('Coordinación: Monitoreo sin reemplazos lo dice, y fuera de una inasistencia no se puede guardar',()=>fixture('type=programada&coordination',async page=>{
  await chooseCoordination(page,'MON-1 - Central · Monitoreo');
  await selection(page).getByRole('radio',{name:/Mario Monitor/}).check();
  await pick(page,'Turno a cubrir').selectOption('shift');
  assert.equal(await page.getByText(/No hay otros monitores libres en esta Compañía/).isVisible(),true);
  await pick(page,'Incidente').selectOption('general');
  assert.equal(await page.getByText(/En los puestos de Coordinación solo se registran inasistencias/).first().isVisible(),true);
  await page.getByRole('button',{name:'Finalizar',exact:true}).click();
  assert.equal(await page.getByTestId('saved').textContent(),'');
  await choose(page,'Cliente','Cliente');
  await choose(page,'Punto','Punto');
  await selection(page).getByRole('checkbox',{name:/Ana Persona/}).check();
  await page.getByRole('button',{name:'Finalizar',exact:true}).click();
  await page.waitForFunction(()=>!!document.querySelector('[data-testid="saved"]')?.textContent);
  const result=await saved(page);
  assert.deepEqual([result.coordinationPostId,result.clientId,result.pointId],['','client','point']);
}));
