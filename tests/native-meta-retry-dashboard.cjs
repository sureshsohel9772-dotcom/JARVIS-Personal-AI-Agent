'use strict';
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const path = require('node:path');
const root = path.resolve(process.argv[2] || '.');
const html = fs.readFileSync(path.join(root, 'index.html'), 'utf8');
assert.equal(html, fs.readFileSync(path.join(root, 'app/src/main/assets/index.html'), 'utf8'), 'HTML copies must be identical');
function extract(start, end) {
  const a = html.indexOf(start), b = html.indexOf(end, a);
  assert.ok(a >= 0 && b > a, 'Real dashboard source must be present');
  return html.slice(a,b);
}
const bridge = extract('(function initJarvisAccessibilityBridge() {', '\nfunction setA11yPanelResult');
const controls = extract('async function runTaskControlFromDashboard(', '\nasync function confirmWaitingStepFromDashboard()');
async function scenario({confirm=true, response={ok:true,code:'RETRY_AUTHORIZED',detail:'checking Meta AI'}, scene='2', twice=false, missing=false}={}) {
  const reqs = [];
  const btn = {dataset:{taskId:'test-task',scene}, disabled:false};
  const status = {style:{}, textContent:''};
  const log = {innerText:''};
  const snapshot = {currentTask:{state:'WAITING_USER'}};
  let rendered = 0;
  const w = {addEventListener(){}, dispatchEvent(){}, confirm:()=>confirm};
  w.JarvisAndroid = {postMessage(raw) {
    const message = JSON.parse(raw);
    reqs.push(message);
    setImmediate(()=>w.__jarvisOnBridgeMessage(JSON.stringify({...response,requestId:message.requestId,snapshot})));
  }};
  const context = vm.createContext({window:w,document:{getElementById:id=>id==='nativeMetaRetryBtn'?btn:id==='nativeMetaRetryStatus'?status:id==='taskLog'?log:null},console,setTimeout,clearTimeout,
    renderTaskEngineSnapshot(){rendered++;}, CustomEvent:function(){}});
  vm.runInContext(bridge,context);
  // Verify the private bridge function has not accidentally leaked globally.
  assert.equal(vm.runInContext('typeof callBridge',context),'undefined');
  if (missing) delete w.jarvisTaskEngine.authorizeNativeMetaRetry;
  vm.runInContext(controls,context);
  const result=await vm.runInContext('authorizeNativeMetaRetryFromDashboard()',context);
  if (twice) await vm.runInContext('authorizeNativeMetaRetryFromDashboard()',context);
  return {reqs,status,btn,result,rendered,log};
}
(async()=>{
  let r=await scenario();
  assert.equal(r.reqs.length,1);
  assert.deepEqual({action:r.reqs[0].action,taskId:r.reqs[0].taskId,sceneNumber:r.reqs[0].sceneNumber,confirmedNotSent:r.reqs[0].confirmedNotSent,allowEmptyHome:r.reqs[0].allowEmptyHome},{action:'authorizeNativeMetaRetry',taskId:'test-task',sceneNumber:2,confirmedNotSent:true,allowEmptyHome:true});
  assert.equal(r.result.ok,true);
  assert.match(r.status.textContent,/RETRY_AUTHORIZED/);
  assert.equal(r.rendered,1);
  assert.equal(r.btn.disabled,false);
  r=await scenario({confirm:false});
  assert.equal(r.reqs.length,0);
  r=await scenario({scene:'0'});
  assert.equal(r.reqs.length,0);
  r=await scenario({response:{ok:false,code:'RETRY_NOT_ELIGIBLE',detail:'No Send was dispatched'}});
  assert.equal(r.reqs.length,1);
  assert.match(r.status.textContent,/RETRY_NOT_ELIGIBLE/);
  assert.match(r.status.textContent,/No Send was dispatched/);
  r=await scenario({missing:true});
  assert.equal(r.reqs.length,0);
  assert.match(r.status.textContent,/BRIDGE_UNAVAILABLE/);
  console.log('Native Meta AI Retry dashboard bridge: 5 scenarios passed');
})().catch(e=>{console.error(e);process.exit(1)});
