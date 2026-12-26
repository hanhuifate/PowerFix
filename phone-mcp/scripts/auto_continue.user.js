// ==UserScript==
// @name         Phone MCP · Gemini 续接
// @namespace    phonemcp.local
// @version      1.2.0
// @match        https://gemini.google.com/*
// @grant        GM_xmlhttpRequest
// @grant        GM_registerMenuCommand
// @connect      *
// @noframes
// ==/UserScript==
(() => {
  'use strict';
  const cfg = {
    keepalive: 10000, poll: 1200, cooldown: 4500, stable: 2200, max: 8, // 0 关闭次数保护
    message: '继续', done: /\[\[DONE\]\]/i,
    limit: /工具.{0,12}(上限|次数已用完)|调用.{0,8}上限|tool (call )?limit|中断.{0,12}继续/i,
    requireLimit: true,
    input: ['rich-textarea [contenteditable="true"]','[role="textbox"][contenteditable="true"]','textarea','[contenteditable="true"]'],
    send: ['button[aria-label*="发送"]','button[aria-label*="Send" i]','[role="button"][aria-label*="发送"]'],
    generating: ['button[aria-label*="停止生成"]','button[aria-label*="停止回答"]','button[aria-label*="Stop response" i]','button[aria-label*="Stop generating" i]','[aria-busy="true"]'],
    reply: ['model-response','[data-message-author-role="assistant"]','[role="article"][aria-label*="Gemini"]']
  };
  const visible = e => e.getClientRects().length && getComputedStyle(e).visibility !== 'hidden';
  const all = key => {
    for(const selector of cfg[key]){
      const list=[...document.querySelectorAll(selector)].filter(visible);
      if(list.length)return list;
    }
    return [];
  };
  const reply = () => all('reply').at(-1);
  const draft = e => (e.value ?? e.innerText ?? '').trim();
  let lastNode, url, running=false, generation=0, page, sent, previous, changed, last, count, polling=false;
  function pause(){running=false; generation++; url=null; document.title=document.title.replace(/^▶ MCP · /,'');}
  function toggle(){
    if(running)return pause();
    const raw=prompt('粘贴手机 MCP 完整 HTTPS 地址（仅本标签内存使用）');
    if(!raw)return;
    const u=new URL(raw);
    if(u.protocol!=='https:'||u.username||u.password||u.search||u.hash||!/^\/(?:aat\/)?mcp\/[\w-]{43}\/?$/.test(u.pathname))return;
    url=u.href.replace(/\/$/,'')+'/session/status';
    page=location.href; generation++; running=true; last=changed=Date.now(); count=0;
    lastNode=reply(); sent=previous=lastNode?.innerText; // do not send against an old reply
    document.title='▶ MCP · '+document.title;
  }
  let renewed=0;
  function status(renew=false){
    return new Promise(resolve=>GM_xmlhttpRequest({method:renew?'POST':'GET',url:renew?url.replace(/status$/,'keepalive'):url,anonymous:true,redirect:'error',timeout:5000,
      onload:r=>{
        if(r.status===503)return resolve({busy:true});
        try{resolve(r.status===200?JSON.parse(r.responseText):null);}catch{resolve(null);}
      },onerror:()=>resolve(null),ontimeout:()=>resolve(null),onabort:()=>resolve(null)}));
  }
  function ready(s,g){
    if(!running||g!==generation)return false;
    if(s?.busy && !s.state)return false;
    if(!s||s.state!=='active'||s.stopped||location.href!==page){pause();return false;}
    return !s.busy && !all('generating').length;
  }
  async function tick(){
    if(!running||polling)return;
    polling=true;
    const g=generation;
    try{
      const text=reply()?.innerText;
      const renew=cfg.keepalive>0 && all('generating').length>0 && Date.now()-renewed>=cfg.keepalive;
      if(renew)renewed=Date.now();
      const current=await status(renew);
      if(all('generating').length)changed=Date.now();
      if(!ready(current,g))return;
      if(location.href!==page || (text && cfg.done.test(text)))return pause();
      if(reply()!==lastNode){lastNode=reply();sent=null;changed=Date.now();}
      if(text!==previous || all('generating').length){previous=text;changed=Date.now();return;}
      if(!text||sent===text||Date.now()-changed<cfg.stable||Date.now()-last<cfg.cooldown)return;
      if(cfg.requireLimit&&!cfg.limit.test(text))return;
      if(cfg.max && count>=cfg.max)return pause();
      const inputs=all('input'), box=inputs[0];
      if(inputs.length!==1||draft(box)||reply()?.innerText!==text)return;
      box.focus();
      if(box.isContentEditable)document.execCommand('insertText',false,cfg.message);
      else {
        Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype,'value').set.call(box,cfg.message);
        box.dispatchEvent(new Event('input',{bubbles:true}));
      }
      const ok=ready(await status(),g), buttons=all('send');
      if(!ok||!running||g!==generation||buttons.length!==1||buttons[0].disabled||buttons[0].getAttribute('aria-disabled')==='true'
          ||reply()?.innerText!==text||draft(box)!==cfg.message||!box.isConnected){
        if(draft(box)===cfg.message){if(box.isContentEditable)box.textContent='';else box.value='';
          box.dispatchEvent(new Event('input',{bubbles:true}));}
        return;
      }
      sent=text; last=Date.now(); count++; buttons[0].click();
    }catch{if(g===generation)pause();}finally{polling=false;}
  }
  GM_registerMenuCommand('启动 / 暂停续接（Alt+Shift+J）',toggle);
  GM_registerMenuCommand('校验选择器',()=>alert(['input','send','generating','reply'].map(k=>k+' '+all(k).length).join('\n')));
  addEventListener('keydown',e=>{if(e.altKey&&e.shiftKey&&e.code==='KeyJ'&&!e.repeat)toggle();});
  setInterval(tick,cfg.poll);
})();
