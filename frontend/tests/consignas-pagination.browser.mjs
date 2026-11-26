import assert from 'node:assert/strict';
import {test,before,after} from 'node:test';
const {chromium}=await import(process.env.PLAYWRIGHT_MODULE||'playwright');
const base=process.env.UI_TEST_URL||'http://localhost:5174';
let browser;
before(async()=>{browser=await chromium.launch({headless:true,executablePath:process.env.UI_TEST_BROWSER});});
after(async()=>{await browser?.close();});
const item=index=>({source:'REVIEW',data:{id:`review-${index}`,title:`Propuesta ${index}`,instruction:'Instrucción',submittedAt:'2026-11-25T15:00:00Z',schedule:'Todo el tiempo',priority:'Normal',companyName:'Compañía A',clientName:'Cliente',pointName:'Punto A',postName:'Puesto',submittedBy:'Agente',pointId:'point-a',postId:'post-a'}});
const catalog=[{company:'Compañía A',client:'Cliente',city:'Guayaquil',point:'Punto A',post:'Puesto',responsible:'Agente'},
  {company:'Compañía B',client:'Cliente',city:'Guayaquil',point:'Punto B',post:'Puesto B',responsible:'Otro agente'}];
async function fixture(run,id=''){
  const page=await browser.newPage();page.setDefaultTimeout(10000);
  const requests=[];let fail=false;const errors=[];
  page.on('pageerror',error=>errors.push(error.message));
  await page.route('**/api/**',async route=>{
    const url=new URL(route.request().url()),path=url.pathname.replace(/^\/dev\.comando/,'');
    if(path==='/api/consignments/executions/summary')return route.fulfill({json:{postsWithRecords:2,metrics:{reliefRunning:0,reliefOverdue:0,patrolRunning:7,adhocActive:560,critical:0},catalog}});
    if(path==='/api/consignments/executions/export'){requests.push({export:true,...Object.fromEntries(url.searchParams)});return route.fulfill({json:Array.from({length:560},(_,i)=>item(i))});}
    if(path.startsWith('/api/consignments/executions/item/'))return route.fulfill({json:item(999)});
    if(path==='/api/consignments/executions'){
      const params=Object.fromEntries(url.searchParams);requests.push(params);
      if(fail)return route.fulfill({status:500,json:{message:'Error de consulta completa'}});
      const p=Number(params.page),size=Number(params.size);
      return route.fulfill({json:{items:Array.from({length:Math.min(size,560-p*size)},(_,i)=>item(p*size+i)),total:560,page:p,size}});
    }
    return route.fulfill({json:[]});
  });
  try{
    await page.goto(`${base}/tests/fixtures/consignas.html${id?'?id='+encodeURIComponent(id):''}`);
    await page.getByRole('heading',{name:'Ejecuciones (560)',exact:true}).waitFor();
    await run(page,requests,()=>{fail=true});assert.deepEqual(errors,[]);
  }finally{await page.close();}
}
async function select(page,name,option){
  await page.getByRole('combobox',{name,exact:true}).click();await page.getByRole('option',{name:option,exact:true}).click();
}
test('Consignas solicita páginas, conserva filtros, exporta todas y mantiene KPI completos',()=>fixture(async(page,requests)=>{
  assert.equal(await page.locator('.cns-table tbody tr').count(),20);
  await page.getByRole('button',{name:'Página siguiente',exact:true}).click();
  await page.getByText('21–40 de 560 resultados',{exact:true}).waitFor();assert.equal(requests.at(-1).page,'1');
  await page.getByRole('combobox',{name:'Filas por página',exact:true}).selectOption('100');
  await page.getByText('1–100 de 560 resultados',{exact:true}).waitFor();assert.equal(requests.at(-1).size,'100');
  await select(page,'Cliente','Cliente');await select(page,'Compañía','Compañía A');
  await page.getByRole('combobox',{name:'Punto',exact:true}).click();
  assert.equal(await page.getByRole('option',{name:'Punto B',exact:true}).count(),0);
  await page.getByRole('option',{name:'Punto A',exact:true}).click();
  await page.getByPlaceholder('Buscar por código, nombre, cliente, punto, responsable…').fill('agente');
  const before=requests.length;
  await page.getByLabel('Fecha inicio',{exact:true}).fill('2026-11-01');
  assert.equal(requests.length,before,'Editar filtros no consulta antes de Buscar');
  await page.getByRole('button',{name:'Buscar',exact:true}).click();
  await page.getByText('1–100 de 560 resultados',{exact:true}).waitFor();
  assert.equal(requests.at(-1).company,'Compañía A');assert.equal(requests.at(-1).query,'agente');
  assert.equal(requests.at(-1).point,'Punto A');assert.equal(requests.at(-1).dateFrom,'2026-11-01');
  await page.getByRole('button',{name:'Página siguiente',exact:true}).click();await page.getByText('101–200 de 560 resultados',{exact:true}).waitFor();
  assert.equal(requests.at(-1).point,'Punto A');
  const download=page.waitForEvent('download');await page.getByRole('button',{name:'Exportar',exact:true}).click();
  const file=await download;const stream=await file.createReadStream();const chunks=[];for await(const chunk of stream)chunks.push(chunk);
  const csv=Buffer.concat(chunks).toString('utf16le');
  assert.equal(csv.trim().split(/\r?\n/).length,562);assert.equal(requests.at(-1).export,true);
  assert.equal(requests.at(-1).company,'Compañía A');
  assert.equal(await page.locator('.cns-metric').filter({hasText:'Patrullas en curso'}).locator('strong').textContent(),'7');
  await select(page,'Compañía','Compañía B');
  assert.match(await page.getByRole('combobox',{name:'Punto',exact:true}).textContent(),/Todos/);
}));
test('Consignas muestra total desconocido ante error completo y no ofrece exportar',()=>fixture(async(page,requests,fail)=>{
  fail();await page.getByRole('button',{name:'Buscar',exact:true}).click();
  await page.getByRole('heading',{name:'Ejecuciones (—)',exact:true}).waitFor();
  await page.getByText('Error de consulta completa',{exact:true}).waitFor();
  assert.equal(await page.getByRole('button',{name:'Exportar',exact:true}).isDisabled(),true);
  assert.equal(await page.locator('.cns-table tbody tr').count(),1);
}));
test('Consignas abre detalle por id aunque no esté en la página',()=>fixture(async page=>{
  await page.getByRole('dialog',{name:'Detalle de ejecución'}).waitFor();
  assert.match(await page.getByRole('dialog').textContent(),/Propuesta 999/);
},'opr-review-review-999'));
test('Consignas acepta exactamente un año y rechaza el día adicional',()=>fixture(async page=>{
  const from=page.getByLabel('Fecha inicio',{exact:true}),to=page.getByLabel('Fecha fin',{exact:true});
  await from.fill('2025-11-25');await to.fill('2026-11-25');
  assert.equal(await page.getByRole('button',{name:'Buscar',exact:true}).isEnabled(),true);
  await to.fill('2026-11-26');
  assert.equal(await page.getByRole('button',{name:'Buscar',exact:true}).isDisabled(),true);
  await from.fill('2024-02-29');await to.fill('2025-02-28');
  assert.equal(await page.getByRole('button',{name:'Buscar',exact:true}).isEnabled(),true);
  await to.fill('2025-03-01');
  assert.equal(await page.getByRole('button',{name:'Buscar',exact:true}).isDisabled(),true);
}));
