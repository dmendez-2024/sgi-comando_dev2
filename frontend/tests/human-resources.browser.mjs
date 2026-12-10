import assert from 'node:assert/strict';
import {test} from 'node:test';
const {chromium}=await import(process.env.PLAYWRIGHT_MODULE||'playwright');
const base=process.env.UI_TEST_URL||'http://localhost:5186';
test('personal: carga, búsqueda, páginas, filtros, exportación completa, ficha y errores',async()=>{
  const browser=await chromium.launch({headless:true,executablePath:process.env.UI_TEST_BROWSER});
  const page=await browser.newPage({timezoneId:'Asia/Tokyo'});
  try{
    await page.clock.install({time:new Date('2026-12-10T15:00:00Z')});
    const people=Array.from({length:25},(_,i)=>({id:String(i),name:`Colaborador ${String(i).padStart(2,'0')}`,identificationNumber:`001${i}`,role:'AGENTE',companyId:'company',company:'Compañía real',corporateEmail:'persona@example.test',mobilePhone:'+593991234567',idScore:8.5,assignedHours:12,scheduledShifts:1,available:true,cities:['Guayaquil'],skills:[{code:'ACCESS',label:'Control de acceso',level:4}],unavailability:[],transferPending:false}));
    const requests=[];let fail=false,failDetail=false;
    await page.route('**/api/human-resources**',async route=>{
      const url=new URL(route.request().url());requests.push(url);
      if(url.pathname.endsWith('/0')){
        if(failDetail)return route.fulfill({status:500,json:{message:'Ficha temporalmente no disponible'}});
        return route.fulfill({json:{person:people[0],history:[{post:'Puesto real',startsAt:'2026-12-08T12:00:00Z',endsAt:'2026-12-09T00:00:00Z',status:'ASSIGNED'}]}});
      }
      if(fail)return route.fulfill({status:500,json:{message:'Consulta temporalmente no disponible'}});
      const q=url.searchParams.get('q')||'',availability=url.searchParams.get('availability');
      const filtered=people.filter(p=>p.name.includes(q)&&availability!=='UNAVAILABLE');
      const size=Number(url.searchParams.get('size')),offset=Number(url.searchParams.get('page'))*size;
      await route.fulfill({json:{weekStart:'2026-12-07',weekEnd:'2026-12-13',referenceHours:44,total:filtered.length,page:offset/size,size,
        summary:{people:filtered.length,available:filtered.length,idAverage:filtered.length?8.5:null,utilization:filtered.length?12/44:null,unassigned:0,overloaded:0},
        options:{companies:[{value:'company',label:'Compañía real'}],roles:[{value:'AGENTE',label:'AGENTE'}],cities:[{value:'Guayaquil',label:'Guayaquil'}],skills:[{value:'ACCESS',label:'Control de acceso'}]},items:filtered.slice(offset,offset+size)}});
    });
    await page.goto(`${base}/tests/fixtures/human-resources.html`);
    await page.getByRole('button',{name:'Ver a Colaborador 00',exact:true}).waitFor();
    assert.equal(requests[0].searchParams.get('weekStart'),'2026-12-07');
    assert.equal(await page.getByRole('button',{name:/^Ver a Colaborador/}).count(),20);
    assert.equal(await page.getByRole('combobox',{name:'Género',exact:true}).isDisabled(),true);
    await page.getByRole('button',{name:'Página siguiente'}).click();
    await page.getByRole('button',{name:'Ver a Colaborador 24',exact:true}).waitFor();
    assert.equal(await page.getByRole('button',{name:/^Ver a Colaborador/}).count(),5);
    const download=page.waitForEvent('download');await page.getByRole('button',{name:'Exportar',exact:true}).click();
    const file=await download;assert.equal(file.suggestedFilename(),'recurso_humano_2026-12-07.csv');
    const stream=await file.createReadStream();const chunks=[];for await(const chunk of stream)chunks.push(chunk);
    const csv=Buffer.concat(chunks).toString('utf16le');assert.ok(csv.includes('Colaborador 00'));assert.ok(csv.includes('Colaborador 24'));
    await page.getByRole('textbox',{name:'Buscar personal',exact:true}).fill('Colaborador 00');
    await page.getByRole('button',{name:'Buscar',exact:true}).click();
    await page.getByRole('button',{name:'Ver a Colaborador 00',exact:true}).waitFor();
    assert.equal(await page.getByRole('button',{name:/^Ver a Colaborador/}).count(),1);
    failDetail=true;await page.getByRole('button',{name:'Ver a Colaborador 00',exact:true}).click();
    await page.getByRole('button',{name:'Reintentar ficha'}).waitFor();failDetail=false;
    await page.getByRole('button',{name:'Reintentar ficha'}).click();
    await page.getByText('Puesto real',{exact:false}).waitFor();
    await page.getByText('persona@example.test',{exact:true}).waitFor();
    await page.keyboard.press('Escape');
    await page.getByRole('button',{name:'Limpiar filtros'}).click();
    await page.getByRole('button',{name:'Ver a Colaborador 19',exact:true}).waitFor();
    await page.getByRole('combobox',{name:'Disponibilidad',exact:true}).selectOption('UNAVAILABLE');
    await page.getByRole('button',{name:'Buscar',exact:true}).click();
    await page.getByText('No hay personal que coincida con los filtros en su alcance.',{exact:true}).waitFor();
    assert.equal(await page.getByRole('button',{name:'Exportar',exact:true}).isDisabled(),true);
    fail=true;await page.getByRole('button',{name:'Limpiar filtros'}).click();
    await page.getByRole('button',{name:'Reintentar',exact:true}).waitFor();fail=false;
    await page.getByRole('button',{name:'Reintentar',exact:true}).click();
    await page.getByRole('button',{name:'Ver a Colaborador 00',exact:true}).waitFor();
  }finally{await browser.close()}
});
