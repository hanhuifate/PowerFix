import {test} from 'node:test';
import assert from 'node:assert/strict';
import vm from 'node:vm';
import {readFileSync} from 'node:fs';
const src=readFileSync(new URL('../scripts/auto_continue.user.js',import.meta.url),'utf8');
function setup(states){
  let tick,start,time=0,sends=0;
  const el={getClientRects:()=>[1]};
  const box={...el,isContentEditable:true,isConnected:true,innerText:'',focus(){},dispatchEvent(){},
    set textContent(v){this.innerText=v}};
  const reply={...el,innerText:'old'};
  const send={...el,getAttribute:()=>null,click(){sends++;box.innerText=''}};
  const dom={'model-response':reply,'rich-textarea [contenteditable="true"]':box,'button[aria-label*="发送"]':send};
  const document={title:'test',querySelectorAll:s=>dom[s]?[dom[s]]:[],execCommand:(_,b,text)=>box.innerText=text};
  vm.runInNewContext(src,{document,URL,location:{href:'https://gemini.google.com/app/1'},Event,
    prompt:()=> 'https://demo.example/mcp/'+'a'.repeat(43),getComputedStyle:()=>({visibility:'visible'}),
    GM_registerMenuCommand:(name,cb)=>{start??=cb},addEventListener(){},setInterval:fn=>tick=fn,
    Date:{now:()=>time},GM_xmlhttpRequest:r=>r.onload({status:200,responseText:JSON.stringify({state:states.shift()??'active'})})});
  start();reply.innerText='工具调用上限';
  return {box,reply,tick:async()=>{time+=5000;await tick()},sent:()=>sends};
}
test('one send per stable reply',async()=>{const h=setup([]);await h.tick();await h.tick();await h.tick();assert.equal(h.sent(),1)});
for(const state of ['idle','done','stopped'])test('abort between fill and click: '+state,async()=>{
  const h=setup(['active','active',state]);await h.tick();await h.tick();await h.tick();
  assert.equal(h.sent(),0);assert.equal(h.box.innerText,'');
});
test('preserve drafts and honor done marker',async()=>{
  const h=setup([]);h.box.innerText='draft';await h.tick();await h.tick();assert.equal(h.box.innerText,'draft');
  h.box.innerText='';h.reply.innerText+=' [[DONE]]';await h.tick();await h.tick();assert.equal(h.sent(),0);
});
