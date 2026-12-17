import assert from 'node:assert/strict';
import {test} from 'node:test';
const {chromium}=await import(process.env.PLAYWRIGHT_MODULE||'playwright');
const base=process.env.UI_TEST_URL||'http://localhost:5186';
test('personal: carga, búsqueda, páginas, filtros, exportación completa, ficha y errores',async()=>{
  const browser=await chromium.launch({headless:true,executablePath:process.env.UI_TEST_BROWSER});
  const page=await browser.newPage({timezoneId:'Asia/Tokyo'});
  try{
    await page.clock.install({time:new Date('2026-12-10T15:00:00Z')});
    const PERIOD={from:'2026-12-10',to:'2027-02-03',days:56,publishedDays:56,capacity:504,scheduled:453.6,utilization:90,underutilization:10,unscheduled:50.4,status:'CALCULADO'};
    const people=Array.from({length:25},(_,i)=>({id:String(i),name:`Colaborador ${String(i).padStart(2,'0')}`,identificationNumber:`001${i}`,role:'AGENTE',companyId:'company',company:'Compañía real',corporateEmail:'persona@example.test',mobilePhone:'+593991234567',idScore:8.5,assignedHours:12,scheduledShifts:1,available:true,cities:['Guayaquil'],skills:[{code:'ACCESS',label:'Control de acceso',level:4}],unavailability:[],transferPending:false}));
    people.forEach((p,i)=>Object.assign(p,{birthDate:`${2006-i}-12-10`,employmentStartDate:'2024-12-10',ageYears:20+i,serviceDays:730,serviceMonths:24,serviceYears:2,genero:i%2?'F':'M'}));
    // Utilización por turno (UtilizationDataService): 90 % calculado, nivel moderado.
    people.forEach(p=>Object.assign(p,{utilization:{rotation:'6-2',anchor:'2026-12-10',targetHours:12,unassigned:false,status:'CALCULADO',level:'moderate',
      p7:{...PERIOD,days:7,publishedDays:7,capacity:72,scheduled:64.8,unscheduled:7.2},p56:PERIOD,published:null,posts:[],emptyDays:[],conflicts:[],notes:[]}}));
    const requests=[];let fail=false,failDetail=false;
    await page.route('**/api/human-resources**',async route=>{
      const url=new URL(route.request().url());requests.push(url);
      if(url.pathname.endsWith('/0')){
        if(failDetail)return route.fulfill({status:500,json:{message:'Ficha temporalmente no disponible'}});
        return route.fulfill({json:{person:people[0],history:[{post:'Puesto real',startsAt:'2026-12-08T12:00:00Z',endsAt:'2026-12-09T00:00:00Z',status:'ASSIGNED'}]}});
      }
      if(fail)return route.fulfill({status:500,json:{message:'Consulta temporalmente no disponible'}});
      const q=url.searchParams.get('q')||'',availability=url.searchParams.get('availability');
      const bound=(value,from,to)=>(!from||value>=Number(from))&&(!to||value<=Number(to));
      const gender=url.searchParams.get('gender')||'';
      const filtered=people.filter(p=>p.name.includes(q)&&availability!=='UNAVAILABLE'&&(!gender||p.genero===gender)
        &&bound(p.ageYears,url.searchParams.get('ageFrom'),url.searchParams.get('ageTo'))
        &&bound(p[{DAYS:'serviceDays',MONTHS:'serviceMonths',YEARS:'serviceYears'}[url.searchParams.get('serviceUnit')||'YEARS']],url.searchParams.get('serviceFrom'),url.searchParams.get('serviceTo')));
      const size=Number(url.searchParams.get('size')),offset=Number(url.searchParams.get('page'))*size;
      await route.fulfill({json:{weekStart:'2026-12-07',weekEnd:'2026-12-13',referenceHours:44,total:filtered.length,page:offset/size,size,
        summary:{people:filtered.length,available:filtered.length,idAverage:filtered.length?8.5:null,utilization56:filtered.length?90:null,unassigned:0,overloaded:0,undetermined:0,incomplete:0,conflicts:0,unscheduled56:0},
        options:{companies:[{value:'company',label:'Compañía real'}],roles:[{value:'AGENTE',label:'AGENTE'}],cities:[{value:'Guayaquil',label:'Guayaquil'}],skills:[{value:'ACCESS',label:'Control de acceso'}],genders:[{value:'F',label:'F'},{value:'M',label:'M'}]},items:filtered.slice(offset,offset+size)}});
    });
    await page.goto(`${base}/tests/fixtures/human-resources.html`);
    await page.getByRole('button',{name:'Ver a Colaborador 00',exact:true}).waitFor();
    assert.equal(requests[0].searchParams.get('weekStart'),'2026-12-07');
    assert.equal(await page.getByRole('button',{name:/^Ver a Colaborador/}).count(),20);
    const genderFilter=page.getByRole('combobox',{name:'Género',exact:true});
    assert.equal(await genderFilter.isDisabled(),false);
    await genderFilter.selectOption({label:'Masculino'});
    await page.getByRole('button',{name:'Buscar',exact:true}).click();
    await page.getByRole('heading',{name:'Personal (13)',exact:true}).waitFor();
    assert.equal(requests.at(-1).searchParams.get('gender'),'M');
    assert.equal(await page.getByRole('cell',{name:'Femenino',exact:true}).count(),0);
    await genderFilter.selectOption('');
    await page.getByRole('button',{name:'Buscar',exact:true}).click();
    await page.getByRole('heading',{name:'Personal (25)',exact:true}).waitFor();
    const ageFrom=page.getByRole('spinbutton',{name:'Desde · Rango de edad',exact:true});
    const ageTo=page.getByRole('spinbutton',{name:'Hasta · Rango de edad',exact:true});
    const serviceFrom=page.getByRole('spinbutton',{name:'Desde · Rango de servicio',exact:true});
    const serviceTo=page.getByRole('spinbutton',{name:'Hasta · Rango de servicio',exact:true});
    await ageFrom.fill('19');await ageFrom.press('ArrowUp');assert.equal(await ageFrom.inputValue(),'20');
    await ageTo.fill('24');await serviceFrom.fill('2');await serviceTo.fill('2');
    await page.getByRole('button',{name:'Buscar',exact:true}).click();
    await page.getByRole('heading',{name:'Personal (5)',exact:true}).waitFor();
    assert.equal(requests.at(-1).searchParams.get('ageFrom'),'20');
    assert.equal(requests.at(-1).searchParams.get('serviceUnit'),'YEARS');
    await page.getByRole('combobox',{name:'Unidad · Rango de servicio',exact:true}).selectOption('MONTHS');
    await page.getByRole('button',{name:'Buscar',exact:true}).click();
    await page.getByRole('heading',{name:'Personal (0)',exact:true}).waitFor();
    await serviceFrom.fill('24');await serviceTo.fill('24');await page.getByRole('button',{name:'Buscar',exact:true}).click();
    await page.getByRole('heading',{name:'Personal (5)',exact:true}).waitFor();
    await page.getByRole('combobox',{name:'Unidad · Rango de servicio',exact:true}).selectOption('DAYS');
    await serviceFrom.fill('730');await serviceTo.fill('730');
    const daysResponse=page.waitForResponse(r=>r.url().includes('/api/human-resources?')&&new URL(r.url()).searchParams.get('serviceUnit')==='DAYS');
    await page.getByRole('button',{name:'Buscar',exact:true}).click();await daysResponse;
    await page.getByRole('heading',{name:'Personal (5)',exact:true}).waitFor();
    assert.equal(await ageFrom.inputValue(),'20');
    const rangedDownload=page.waitForEvent('download');await page.getByRole('button',{name:'Exportar',exact:true}).click();
    const rangedFile=await rangedDownload;const rangedStream=await rangedFile.createReadStream();const rangedChunks=[];for await(const chunk of rangedStream)rangedChunks.push(chunk);
    const rangedCsv=Buffer.concat(rangedChunks).toString('utf16le');assert.ok(rangedCsv.includes('Colaborador 04'));assert.equal(rangedCsv.includes('Colaborador 05'),false);
    assert.equal(requests.at(-1).searchParams.get('serviceUnit'),'DAYS');assert.equal(requests.at(-1).searchParams.get('serviceFrom'),'730');
    await ageFrom.fill('30');await ageTo.fill('20');const countBeforeInvalid=requests.length;
    await page.getByRole('button',{name:'Buscar',exact:true}).click();
    await page.getByText('Rango de edad: Desde no puede superar Hasta.',{exact:true}).waitFor();assert.equal(requests.length,countBeforeInvalid);
    await page.getByRole('button',{name:'Limpiar filtros'}).click();
    await page.getByRole('button',{name:'Ver a Colaborador 19',exact:true}).waitFor();
    assert.equal(await ageFrom.inputValue(),'');assert.equal(await serviceFrom.inputValue(),'');
    assert.equal(await page.getByRole('combobox',{name:'Unidad · Rango de servicio',exact:true}).inputValue(),'YEARS');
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
    await page.getByText('20 años',{exact:true}).waitFor();
    await page.getByText('10/12/2006',{exact:true}).waitFor();
    await page.getByRole('dialog').getByText('Masculino',{exact:true}).waitFor();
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
