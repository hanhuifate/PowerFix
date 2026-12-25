import {test} from 'node:test';
import assert from 'node:assert/strict';
import {createRelay,secret,tools,instructions} from './relay.mjs';
import {readFileSync} from 'node:fs';

test('same tool contract on Android and relay',()=>{
  assert.deepEqual(tools,JSON.parse(readFileSync(new URL('../assets/phone-tools.json',import.meta.url),'utf8')));
  assert.deepEqual(tools.filter(t=>t.annotations.readOnlyHint).map(t=>t.name).sort(),
    ['phone_apps','phone_device','phone_display','phone_find','phone_ocr','phone_ready','phone_screen','phone_wait']);
  assert.match(instructions,/Never say you cannot/);
});

test('single-use routing, authorization, validation and offline handling',async t=>{
  const a=secret(), b=secret(), srv=createRelay(a,b);
  await new Promise(r=>srv.listen(0,'127.0.0.1',r));
  t.after(()=>{srv.closeAllConnections();srv.close()});
  const base='http://127.0.0.1:'+srv.address().port;
  function post(path,data={},headers={}) {
    return fetch(base+path,{method:'POST',headers:{'content-type':'application/json',...headers},body:JSON.stringify(data)});
  }
  const mcp='/mcp/'+a;
  async function rpc(method,params={}) {
    return (await post(mcp,{id:1,jsonrpc:'2.0',method,params})).json();
  }
  const call=(name,args={})=>rpc('tools/call',{name,arguments:args});
  const device=(path,data)=>post('/device/'+path,data,{authorization:'Bearer '+b});
  assert.equal((await post('/mcp/'+b)).status,404);
  assert.equal((await post('/device/poll',{}, {authorization:'Bearer '+a})).status,404);
  assert.equal((await post(mcp,{}, {origin:'https://bad.example'})).status,403);
  const init=await rpc('initialize',{protocolVersion:'2025-06-18'});
  assert.equal(init.result.protocolVersion,'2025-06-18');
  assert.match(init.result.instructions,/phone_ready/);
  assert.equal((await rpc('tools/list')).result.tools.length,23);
  assert.equal((await call('phone_screen')).result.isError,true);
  assert.equal((await call('shell')).error.code,-32602);
  assert.equal((await call('phone_display',{cmd:'id'})).error.code,-32602);
  const rev='12345678-0000-4000-8000-000000000000';
  const args={revision:rev,id:2,x:135,y:150};
  assert.equal((await call('phone_tap',{...args,x:-1})).error.code,-32602);
  for(const [name,data] of [
    ['phone_launch',{package:'com.demo/Bad'}],['phone_launch',{package:'foo'}],['phone_launch',{}],
    ['phone_search',{revision:rev,id:1,text:'test\nsubmit'}],
    ['phone_search',{revision:rev,id:1,text:'a'.repeat(97)}],
    ['phone_back',{}],['phone_device',{read:'history'}]
  ]) assert.equal((await call(name,data)).error.code,-32602);
  for(const [name,data] of [
    ['phone_apps',{}],['phone_ready',{}],['phone_launch',{name:'计算器'}],['phone_launch',{package:'com.demo.shop'}],
    ['phone_search',{revision:rev,id:1,text:'降噪耳机'}],['phone_back',{revision:rev}],['phone_device',{}],
    ['phone_act',{text:'7'}],['phone_query',{text:'耳机'}]
  ]) assert.equal((await call(name,data)).result.isError,true);
  assert.equal((await call('phone_click',{revision:rev,id:400})).error.code,-32602);
  assert.equal((await call('phone_click',{revision:rev,id:399})).result.isError,true);
  assert.equal((await call('phone_wait',{ms:200})).result.isError,true);
  assert.equal((await call('phone_global',{action:'home'})).result.isError,true);
  const poll=device('poll');
  await new Promise(r=>setTimeout(r,80));
  const click=call('phone_tap',args);
  const received=await (await poll).json();
  assert.equal(received.name,'phone_tap');
  assert.deepEqual(received.arguments,args);
  assert.equal((await call('phone_screen')).result.isError,true);
  const msg={id:received.id,result:{performed:true}};
  assert.equal((await device('reply',{...msg,id:'wrong'})).status,409);
  assert.equal((await device('reply',msg)).status,200);
  assert.deepEqual(JSON.parse((await click).result.content[0].text),msg.result);
  assert.equal((await device('reply',msg)).status,409);
});
