import assert from 'node:assert/strict';
import {test,before,after} from 'node:test';
const {chromium}=await import(process.env.PLAYWRIGHT_MODULE||'playwright');
const base=process.env.UI_TEST_URL||'http://localhost:5174';
let browser;
before(async()=>{browser=await chromium.launch({headless:true,executablePath:process.env.UI_TEST_BROWSER})});
after(async()=>{await browser?.close()});
const result=state=>[{shiftOccurrenceId:'overlap',state,blockers:state==='RED'?[{code:'OVERLAP',message:'Ocupado'}]:[],warnings:[]}];
async function state(page,expected){await page.waitForFunction(value=>document.querySelector('[data-testid="state"]')?.textContent===value&&document.querySelector('[data-testid="busy"]')?.textContent==='false',expected)}

test('el agente anterior consulta disponibilidad nueva al seleccionarlo después de reasignar',async()=>{
  const page=await browser.newPage();let changed=false,requestsA=0,requestsB=0;
  try{
    await page.route('**/fixture-api/evaluation?*',route=>{
      const employee=new URL(route.request().url()).searchParams.get('employee');
      if(employee==='A')requestsA++;else requestsB++;
      return route.fulfill({json:result(employee==='A'?(changed?'GREEN':'RED'):'RED')});
    });
    await page.goto(`${base}/tests/fixtures/reassignment-availability.html`);
    await page.getByRole('button',{name:'Evaluar A',exact:true}).click();await state(page,'RED');
    changed=true;await Promise.all([page.waitForResponse(response=>response.url().includes('employee=B')),page.getByRole('button',{name:'Reasignar a B'}).click()]);await state(page,'RED');
    await page.getByRole('button',{name:'Evaluar A',exact:true}).click();await state(page,'GREEN');
    assert.equal(requestsA,2);assert.equal(requestsB,1);
    assert.equal(await page.getByTestId('error').textContent(),'');
  }finally{await page.close()}
});

test('una respuesta anterior en vuelo no restaura la disponibilidad obsoleta después de reasignar',async()=>{
  const page=await browser.newPage();let requestsA=0,oldRoute;let releaseOld;
  const oldRequested=new Promise(resolve=>releaseOld=resolve);
  try{
    await page.route('**/fixture-api/evaluation?*',async route=>{
      const employee=new URL(route.request().url()).searchParams.get('employee');
      if(employee==='A'&&++requestsA===1){oldRoute=route;releaseOld();return}
      await route.fulfill({json:result(employee==='A'?'GREEN':'RED')});
    });
    await page.goto(`${base}/tests/fixtures/reassignment-availability.html`);
    await page.getByRole('button',{name:'Evaluar A',exact:true}).click();await oldRequested;
    await page.getByRole('button',{name:'Reasignar a B'}).click();await state(page,'RED');
    await page.getByRole('button',{name:'Evaluar A',exact:true}).click();await state(page,'GREEN');
    await oldRoute.fulfill({json:result('RED')});
    // Let the old response settle before checking the cached value on a subsequent selection.
    await page.waitForTimeout(100);
    await page.getByRole('button',{name:'Evaluar B',exact:true}).click();await state(page,'RED');
    await page.getByRole('button',{name:'Evaluar A',exact:true}).click();await state(page,'GREEN');
    assert.equal(requestsA,2);assert.equal(await page.getByTestId('error').textContent(),'');
  }finally{await page.close()}
});
