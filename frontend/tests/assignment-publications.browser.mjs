import assert from 'node:assert/strict';
import {test,before,after} from 'node:test';
const {chromium}=await import(process.env.PLAYWRIGHT_MODULE||'playwright');
const base=process.env.UI_TEST_URL||'http://localhost:5179';
let browser;
before(async()=>{browser=await chromium.launch({headless:true,executablePath:process.env.UI_TEST_BROWSER})});
after(async()=>{await browser?.close()});
const row=(version,active,publishedBy,modifiedBy)=>({version,active,publishedBy,modifiedBy,publishedAt:'2026-12-07T15:00:00-05:00',modifiedAt:'2026-12-07T13:00:00-05:00',effectiveFrom:'2026-12-08',reason:'Publicación de revisión'});
test('el Borrador conserva la versión vigente y se identifican modificador y publicador por separado',async()=>{
 const page=await browser.newPage();try{
  let count=0;
  await page.route('**/fixture-api/publications',route=>route.fulfill({json:++count===1?[row(1,true,'publicador-inicial','editor-inicial')]:[row(2,true,'coordinador','asistente'),row(1,false,'publicador-inicial','editor-inicial')]}));
  await page.goto(`${base}/tests/fixtures/assignment-publications.html`);
  await page.getByRole('button',{name:'Preparar Borrador desde mañana'}).click();
  assert.equal(JSON.parse(await page.getByTestId('plan').textContent()).publicationVersion,1);
  assert.match(await page.locator('.plan-state').textContent(),/Vigente V1.*La revisión no cambia la operación/);
  await page.getByRole('button',{name:'Publicar V2'}).waitFor();
  await page.locator('.publication-history summary').click();
  await page.getByRole('button',{name:'Ver V1'}).waitFor();
  await page.getByRole('button',{name:'Publicar V2'}).click();
  await page.getByRole('button',{name:'Ver V2'}).waitFor();
  const active=page.locator('.publication-history tbody tr').first();
  assert.match(await active.textContent(),/V2.*Vigente.*coordinador.*asistente/);
  assert.match(await page.locator('.publication-history tbody tr').nth(1).textContent(),/V1.*Histórica/);
 }finally{await page.close()}
});
test('descartar no cambia la versión publicada y solo lectura no ofrece acciones de edición',async()=>{
 const page=await browser.newPage();try{
  await page.goto(`${base}/tests/fixtures/assignment-publications.html`);
  await page.getByRole('button',{name:'Preparar Borrador desde mañana'}).click();
  await page.getByRole('button',{name:'Descartar Borrador'}).click();
  await page.getByRole('button',{name:'Preparar Borrador desde mañana'}).waitFor();
  assert.equal(JSON.parse(await page.getByTestId('plan').textContent()).publicationVersion,1);
  await page.goto(`${base}/tests/fixtures/assignment-publications.html?readonly`);
  await page.locator('.plan-state').waitFor();
  assert.equal(await page.getByRole('button',{name:/Preparar Borrador|Publicar V|Descartar Borrador/}).count(),0);
 }finally{await page.close()}
});
