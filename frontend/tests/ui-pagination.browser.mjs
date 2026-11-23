import assert from 'node:assert/strict';
import {test,before,after} from 'node:test';
const {chromium}=await import(process.env.PLAYWRIGHT_MODULE||'playwright');
const base=process.env.UI_TEST_URL||'http://localhost:5174';
let browser;
before(async()=>{browser=await chromium.launch({headless:true,executablePath:process.env.UI_TEST_BROWSER});});
after(async()=>{await browser?.close();});
async function fixture(run,options={}){
  const page=await browser.newPage(options);
  page.setDefaultTimeout(5000);
  page.on('pageerror',error=>console.error('Error de página:',error.message));
  try{await page.goto(`${base}/tests/fixtures/pagination.html`);await run(page);}catch(error){console.error((await page.locator('body').innerText()).slice(-1400));throw error;}finally{await page.close();}
}
const status=page=>page.locator('.cj-pagination__range');
const size=page=>page.getByRole('combobox',{name:'Filas por página',exact:true});
const settled=page=>page.waitForFunction(()=>document.querySelector('.cj-pagination')?.getAttribute('aria-busy')==='false',undefined,{timeout:5000});

for(const width of [1440,390,320])test(`paginación local ${width}px: tamaño, rango, teclado y navegación oculta con una página`,()=>fixture(async page=>{
  assert.equal(await size(page).inputValue(),'20');
  assert.equal(await status(page).textContent(),'1–20 de 137 resultados');
  await page.getByRole('button',{name:'Página siguiente',exact:true}).focus();
  await page.keyboard.press('Enter');
  assert.equal(await status(page).textContent(),'21–40 de 137 resultados');
  assert.equal(await page.getByRole('button',{name:'Página 2',exact:true}).getAttribute('aria-current'),'page');
  await size(page).selectOption('50');
  assert.equal(await status(page).textContent(),'1–50 de 137 resultados');
  assert.equal(await page.getByLabel('Filas visibles',{exact:true}).textContent(),'50');
  await page.getByRole('button',{name:'Página 3',exact:true}).click();
  assert.equal(await status(page).textContent(),'101–137 de 137 resultados');
  assert.equal(await page.getByRole('button',{name:'Página siguiente',exact:true}).isEnabled(),false);
  await size(page).selectOption('100');
  await page.getByRole('button',{name:'Aplicar filtro',exact:true}).click();
  assert.equal(await page.getByRole('navigation',{name:'Paginación',exact:true}).count(),0);
  assert.equal(await size(page).isVisible(),true);
  await size(page).selectOption('20');
  assert.equal(await status(page).textContent(),'1–15 de 15 resultados');
  assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth>window.innerWidth),false);
  await page.getByRole('button',{name:'Vaciar',exact:true}).click();
  assert.equal(await page.locator('.cj-pagination').count(),0);
},{viewport:{width,height:900},colorScheme:width===320?'dark':'light'}));

for(const scenario of ['supervisiones','operacion','accesos'])test(`${scenario}: usa tamaño y página del servidor y conserva filtros`,()=>fixture(async page=>{
  const requests=[];
  let total=137;
  await page.route('**/api/**',async route=>{
    const url=new URL(route.request().url()),path=url.pathname.replace(/^\/dev\.comando/,'');
    if(path.endsWith('/evaluations/filters'))return route.fulfill({json:{companies:[{id:'company-test',name:'Compañía de prueba',parentId:null}],points:[],posts:[],supervisors:[],agents:[]}});
    if(path==='/api/supervision/evaluations'||path==='/api/operation/executions/paged'||path==='/api/access-control-lists'){
      requests.push(Object.fromEntries(url.searchParams));
      const p=Number(url.searchParams.get('page')),s=Number(url.searchParams.get('size'));
      const current=scenario==='operacion'?Math.min(p,Math.max(0,Math.ceil(total/s)-1)):p;
      const from=current*s,count=Math.max(0,Math.min(s,total-from));
      const items=Array.from({length:count},(_,index)=>{
        const id=`row-${from+index}`;
        if(scenario==='supervisiones')return {id,capturedAt:'2026-11-23T10:00:00Z',pointId:'point-test',postId:id,postCode:id,postName:'Puesto',clientName:'Cliente',pointName:'Punto',agentEmployeeId:id,supervisorName:'Supervisor',agentName:'Agente',vigilanceLevel:'HIGH',cleanlinessLevel:'HIGH',consignmentKnowledgeLevel:'HIGH',situationalLevel:'HIGH',inventoryOverallState:'COMPLETE'};
        if(scenario==='operacion')return {id,executedAt:'2026-11-23T10:00:00Z',module:'PATRULLA',postCode:id,employeeName:'Agente',protocolCode:'P',protocolVersion:1,captureNo:1,evidenceIds:[],flags:[],review:null};
        return {id,identification:id,lastNames:'Prueba',firstNames:'Persona',accreditation:'Visitante',validFrom:'2026-01-01',validUntil:'2026-12-31',status:'ACTIVE',effectiveStatus:'VALID',pointIds:[],points:[],revocations:[]};
      });
      return route.fulfill({json:{items,total,page:current,size:s,counts:{total,passed:100,failed:0,pending:0,errorFinal:0,withoutReview:37}}});
    }
    return route.fulfill({json:[]});
  });
  await page.getByRole('button',{name:scenario,exact:true}).click();
  await settled(page);
  assert.equal(requests.at(-1).size,'20');
  if(scenario==='supervisiones'){
    await page.getByRole('combobox',{name:'Compañía',exact:true}).click();
    await page.getByRole('option',{name:'Compañía de prueba',exact:true}).click();
    await page.getByRole('button',{name:'Buscar',exact:true}).click();await settled(page);
    assert.equal(requests.at(-1).companyId,'company-test');
  }else if(scenario==='operacion'){
    await page.getByRole('button',{name:/^Cumplen/}).click();await settled(page);
    assert.equal(requests.at(-1).filter,'PASSED');
  }else{
    await page.getByRole('combobox',{name:'Estado',exact:true}).selectOption('ACTIVE');
    await page.getByRole('button',{name:'Buscar',exact:true}).click();await settled(page);
    assert.equal(requests.at(-1).status,'ACTIVE');
  }
  await page.getByRole('button',{name:'Página siguiente',exact:true}).click();
  await settled(page);
  assert.equal(requests.at(-1).page,'1');
  const filters={...requests.at(-1)};delete filters.page;delete filters.size;
  await size(page).selectOption('50');
  await settled(page);
  assert.equal(requests.at(-1).page,'0');assert.equal(requests.at(-1).size,'50');
  const after={...requests.at(-1)};delete after.page;delete after.size;
  assert.deepEqual(after,filters);
  await page.getByRole('button',{name:'Página siguiente',exact:true}).click();await settled(page);
  assert.equal(await status(page).textContent(),'51–100 de 137 resultados');
  if(scenario!=='operacion'){
    await page.getByRole('button',{name:'Buscar',exact:true}).click();await settled(page);
    assert.equal(requests.at(-1).page,'0');assert.equal(requests.at(-1).size,'50');
  }
  total=15;
  await page.getByRole('button',{name:'Página siguiente',exact:true}).click();
  await page.waitForFunction(()=>document.querySelector('.cj-pagination__range')?.textContent==='1–15 de 15 resultados');
  await settled(page);
  await size(page).selectOption('100');await settled(page);
  assert.equal(await status(page).textContent(),'1–15 de 15 resultados');
  assert.equal(await page.getByRole('navigation',{name:'Paginación',exact:true}).count(),0);
}));
