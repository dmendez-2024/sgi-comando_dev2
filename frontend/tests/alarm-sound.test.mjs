import {describe,it} from 'node:test';
import assert from 'node:assert/strict';
import {heardAlarmStorageKey,shouldSoundAlarm} from '../src/components/alarmSoundPolicy.ts';

describe('aviso acústico por monitor',()=>{
  it('avisa una alarma nueva que esta estación aún no ha reproducido',()=>{
    assert.equal(shouldSoundAlarm({id:'a',status:'NEW'},new Set()),true);
  });
  it('no avisa una alarma gestionada por otro monitor, ya oída o resuelta',()=>{
    assert.equal(shouldSoundAlarm({id:'a',status:'ACKNOWLEDGED'},new Set()),false);
    assert.equal(shouldSoundAlarm({id:'a',status:'NEW'},new Set(['panic:a'])),false);
    assert.equal(shouldSoundAlarm({id:'b',status:'RESOLVED'},new Set()),false);
  });
  it('separa el historial local de cada identidad',()=>{
    assert.notEqual(heardAlarmStorageKey('monitor-1'),heardAlarmStorageKey('monitor-2'));
  });
});
