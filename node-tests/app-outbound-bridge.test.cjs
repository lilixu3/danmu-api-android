'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const http = require('node:http');
const https = require('node:https');
const { once } = require('node:events');
const { pathToFileURL } = require('node:url');
const path = require('node:path');
const zlib = require('node:zlib');
const { installBridge, eligible } = require('../app/src/main/assets/nodejs-project/app-outbound-bridge.js');
const { validateConfig } = require('../app/src/main/assets/nodejs-project/app-outbound-runtime.js');
const config = { enabled:true, sources:['bahamut','tmdb'],httpVersion:'auto' };

async function fixture(fn) {
  const seen=[];
  const server = http.createServer((req,res)=>{
    const body=[];
    req.on('data',chunk=>body.push(chunk));
    req.on('end',()=>{
      const target=req.headers['x-danmu-outbound-target'];
      seen.push({target, method:req.method, headers:req.headers, body:Buffer.concat(body).toString()});
      if (target && req.headers['x-danmu-outbound-token']!=='offline-secret') {res.writeHead(401,{'X-Danmu-Outbound-Error':'1'});res.end();return;}
      const url=new URL(target || req.url, 'http://localhost');
      if (url.pathname==='/redirect307') {res.writeHead(307,{Location:'https://api.tmdb.org/final'});res.end();return;}
      if (url.pathname==='/redirect') {res.writeHead(302,{Location:'https://api.tmdb.org/final'});res.end();return;}
      if (url.pathname==='/failed') {res.writeHead(502,{'X-Danmu-Outbound-Error':'1'});res.end();return;}
      if (url.pathname==='/slow') {
        res.writeHead(200);res.write('begin');
        const timer=setTimeout(()=>res.end('end'),10000);timer.unref();req.on('close',()=>clearTimeout(timer));return;
      }
      const bytes=Buffer.from(JSON.stringify({method:req.method,body:Buffer.concat(body).toString(),contentType:req.headers['content-type'] || null}));
      res.setHeader('Set-Cookie',['a=1; Path=/','b=2; Path=/']);
      res.setHeader('Content-Type','application/json');
      if (url.pathname==='/gzip') {res.setHeader('Content-Encoding','gzip');res.end(zlib.gzipSync(bytes));}
      else res.end(bytes);
    });
  });
  server.listen(0,'127.0.0.1');await once(server,'listening');
  const endpoint=`http://127.0.0.1:${server.address().port}`;
  const originalFetch=globalThis.fetch;
  const originalRequest=https.request;
  const bridge=installBridge({snapshot:{status:'ready',config,endpoint,token:'offline-secret'}});
  try {await fn({bridge,endpoint,seen});}
  finally {
    bridge.stop();assert.equal(globalThis.fetch,originalFetch);assert.equal(https.request,originalRequest);
    server.closeAllConnections();await new Promise(resolve=>server.close(resolve));
  }
}
test('target, proxy and explicit transport eligibility',()=>{
  const snapshot={config};
  assert.equal(eligible(new URL('https://api.gamer.com.tw/x'),snapshot,{}),true);
  for(const target of ['https://evil.api.gamer.com.tw/x','http://api.gamer.com.tw/x','https://api.gamer.com.tw:444/x','https://a:b@api.gamer.com.tw/x']) assert.equal(eligible(new URL(target),snapshot,{}),false);
  for(const proxy of ['bahamut@https://example.invalid','@https://example.invalid','http://127.0.0.1:7890']) assert.equal(eligible(new URL('https://api.gamer.com.tw/x'),snapshot,{PROXY_URL:proxy}),false);
  assert.equal(eligible(new URL('https://api.gamer.com.tw/x'),snapshot,{PROXY_URL:'tmdb@https://example.invalid'}),true);
  assert.equal(eligible(new URL('https://api.tmdb.org/x'),snapshot,{}, {dispatcher:{}}),false);
  assert.throws(()=>validateConfig({enabled:true,httpVersion:'h1'}));
  assert.throws(()=>validateConfig({dohUrl:'http://resolver.invalid'}));
});
test('native fetch body, URL, cookies and untouched ordinary requests',async()=>fixture(async({endpoint,seen})=>{
  const response=await fetch('https://api.gamer.com.tw/echo?x=1',{method:'POST',body:new URLSearchParams({a:'b'})});
  assert.equal(response.url,'https://api.gamer.com.tw/echo?x=1');
  assert.equal(response.headers.getSetCookie().length,2);
  const copy=response.clone();assert.equal(copy.url,response.url);await copy.text();
  const body=await response.json();assert.equal(body.body,'a=b');assert.match(body.contentType,/application\/x-www-form-urlencoded/);
  await fetch(endpoint+'/ordinary');assert.equal(seen[1].target,undefined);
}));
test('native cross-origin redirects strip credentials and remain enhanced',async()=>fixture(async({seen})=>{
  const response=await fetch('https://api.gamer.com.tw/redirect',{headers:{Authorization:'secret',Cookie:'cookie-secret'}});
  assert.equal(response.url,'https://api.tmdb.org/final');assert.equal(response.redirected,true);await response.text();
  assert.equal(seen.length,2);assert.equal(seen[1].headers.authorization,undefined);assert.equal(seen[1].headers.cookie,undefined);
}));
test('native fetch cancellation during response body',async()=>fixture(async()=>{
  const controller=new AbortController();
  const response=await fetch('https://api.gamer.com.tw/slow',{signal:controller.signal});
  const reading=response.text();controller.abort();await assert.rejects(reading);
}));
test('component failure never falls back to ordinary target fetch',async()=>fixture(async({bridge})=>{
  await assert.rejects(fetch('https://api.gamer.com.tw/failed'),/增强直连/);
  bridge.update({config,status:'failed',reason:'component failed'});
  await assert.rejects(fetch('https://api.gamer.com.tw/echo'),/component failed/);
}));
test('bundled node-fetch POST, gzip, repeated cookies and helper errors',async()=>fixture(async()=>{
  const {default:nodeFetch}=await import(pathToFileURL(path.resolve(__dirname,'../app/src/main/assets/nodejs-project/node_modules/node-fetch/src/index.js')));
  const response=await nodeFetch('https://api.gamer.com.tw/gzip',{method:'POST',body:'node-fetch-body'});
  assert.equal(response.headers.raw()['set-cookie'].length,2);
  assert.equal((await response.json()).body,'node-fetch-body');
  await assert.rejects(nodeFetch('https://api.gamer.com.tw/failed'),/增强直连/);
}));
test('https.request object overload, ESM exports and body writes',async()=>fixture(async()=>{
  const esm=await import('node:https');assert.equal(esm.request,https.request);
  const result=await new Promise((resolve,reject)=>{
    const request=esm.request({hostname:'api.tmdb.org',path:'/post',method:'POST'},res=>{
      const chunks=[];res.on('data',chunk=>chunks.push(chunk));res.on('end',()=>resolve(JSON.parse(Buffer.concat(chunks))));
    });request.on('error',reject);request.write('part1');request.end('part2');
  });
  assert.equal(result.body,'part1part2');
}));
test('native 307 redirects replay the buffered business body once per redirect',async()=>fixture(async({seen})=>{
  const response=await fetch('https://api.gamer.com.tw/redirect307',{method:'POST',body:'business'});
  await response.text();assert.equal(seen.length,2);assert.equal(seen[0].body,'business');assert.equal(seen[1].method,'POST');assert.equal(seen[1].body,'business');
}));
test('cancel blocked upload before contacting the helper',async()=>fixture(async({seen})=>{
  const controller=new AbortController();
  const body=new ReadableStream({pull(){},cancel(){return new Promise(()=>{});}});
  const pending=fetch('https://api.gamer.com.tw/upload',{method:'POST',body,duplex:'half',signal:controller.signal});
  controller.abort();await assert.rejects(pending);assert.equal(seen.length,0);
}));


test('new sources opt in exact hosts, preserve proxies and carry POST bodies once', async()=>fixture(async({bridge,seen,endpoint})=>{
  const groups={dandan:['api.danmaku.weeblify.app','nipaplay.aimes-soft.com'],animeko:['api.animeko.org','danmaku-global.myani.org','danmaku-cn.myani.org','s1.animeko.openani.org','api.bangumi.vip'],douban:['m.douban.com','api.douban.com']};
  const extended={...config,sources:['bahamut','tmdb','dandan','animeko','douban']};
  assert.deepEqual(validateConfig(extended).sources,extended.sources);
  for(const [source,hosts] of Object.entries(groups)) for(const host of hosts) {
    assert.equal(eligible(new URL('https://'+host+'/x'),{config},{}),false);
    assert.equal(eligible(new URL('https://'+host+'/x'),{config:extended},{}),true);
    assert.equal(eligible(new URL('https://'+host+'.evil.test/x'),{config:extended},{}),false);
    for(const proxy of [source+'@https://proxy.test','@https://proxy.test','http://127.0.0.1:7890']) {
      assert.equal(eligible(new URL('https://'+host+'/x'),{config:extended},{PROXY_URL:proxy}),source!=='animeko');
    }
  }
  bridge.update({config:extended,status:'ready',endpoint,token:'offline-secret'});
  for(const host of ['api.danmaku.weeblify.app','api.bangumi.vip','danmaku-global.myani.org','api.douban.com']) {
    const response=await fetch('https://'+host+'/search',{method:'POST',body:'one-business-body'});
    assert.equal((await response.json()).body,'one-business-body');
  }
  assert.equal(seen.length,4);
  assert.ok(seen.every(request=>request.method==='POST' && request.body==='one-business-body'));
}));


test('selected-source diagnostics use node fallback, validate responses, respect proxies and cancel',async()=>{
  const {diagnoseSource}=require('../app/src/main/assets/nodejs-project/app-outbound-diagnostics.js');
  const snapshot={config:{...config,sources:['bahamut','tmdb','dandan','animeko']}};
  const seen=[];
  const result=await diagnoseSource('animeko',snapshot,{}, {fetchImpl:async(url)=>{
    seen.push(new URL(url).hostname);
    if(seen.length===1) throw new Error('primary unavailable');
    return Response.json({id:400602});
  }});
  assert.equal(result.ok,true);assert.deepEqual(seen,['api.bgm.tv','api.bangumi.vip']);
  assert.equal((await diagnoseSource('animeko',snapshot,{PROXY_URL:'animeko@https://proxy.test'},{fetchImpl:()=>{throw new Error('must not send');}})).httpStatus,409);
  assert.equal((await diagnoseSource('dandan',snapshot,{}, {fetchImpl:async()=>new Response('<html>challenge</html>')})).ok,false);
  assert.equal((await diagnoseSource('tmdb',snapshot,{}, {fetchImpl:async()=>Response.json({status_message:'Unauthorized'},{status:401})})).ok,true);
  const controller=new AbortController();controller.abort();
  await assert.rejects(diagnoseSource('animeko',snapshot,{}, {signal:controller.signal,fetchImpl:()=>{throw new Error('must not send');}}),{name:'AbortError'});
});

test('Bilibili diagnostic request follows the core nav endpoint and browser headers',()=>{
  const {diagnosticRequest,diagnosticTargets}=require('../app/src/main/assets/nodejs-project/app-outbound-diagnostics.js');
  const cookie='SESSDATA=diagnostic-secret';
  const request=diagnosticRequest('bilibili',diagnosticTargets.bilibili[0],{BILIBILI_COOKIE:cookie});
  const target=new URL(request.url);
  assert.equal(target.href,'https://api.bilibili.com/x/web-interface/nav');
  assert.match(request.headers['User-Agent'],/Chrome\/120/);
  assert.equal(request.headers.Referer,'https://www.bilibili.com/');
  assert.equal(request.headers.Cookie,cookie);
});

test('source diagnostics distinguish country blocks from a successful TLS connection',async()=>{
 const {diagnoseSource}=require('../app/src/main/assets/nodejs-project/app-outbound-diagnostics.js');
 const snapshot={config:{...config,sources:['dandan']}};
 for(const text of ['error code: 1009\n','<html><title>Access denied</title><script>errorCode: 1009</script></html>']) {
  const blocked=await diagnoseSource('dandan',snapshot,{}, {fetchImpl:async()=>new Response(text,{status:403})});
  assert.equal(blocked.ok,false);assert.equal(blocked.status,403);assert.match(blocked.reason,/地区.*代理/);
 }
 await assert.rejects(diagnoseSource('aiyifan',snapshot,{}, {fetchImpl:()=>assert.fail('unsupported source')}),/Invalid source/);
});

test('Douban opt-in preserves POST body, original query and cookies',async()=>fixture(async({bridge,seen,endpoint})=>{
 bridge.update({config:{...config,sources:['douban']},status:'ready',endpoint,token:'offline-secret'});
 const target='https://api.douban.com/v2/movie/search?start=0';
 await (await fetch(target,{method:'POST',body:'{"q":"test"}',headers:{'Content-Type':'application/json'}})).text();
 await (await fetch('https://m.douban.com/rexxar/api/v2/search?q=test',{headers:{Cookie:'bid=fixture',Referer:'https://m.douban.com/movie/'}})).text();
 assert.equal(seen[0].target,target);assert.equal(seen[0].method,'POST');assert.equal(seen[0].body,'{"q":"test"}');
 assert.equal(seen[1].headers.cookie,'bid=fixture');assert.equal(seen[1].headers.referer,'https://m.douban.com/movie/');
}));

test('Douban diagnostic uses anonymous public details and keeps Cookie optional',async()=>{
 const {diagnoseSource}=require('../app/src/main/assets/nodejs-project/app-outbound-diagnostics.js');
 const snapshot={config:{...config,sources:['douban']}};
 const good=await diagnoseSource('douban',snapshot,{}, {fetchImpl:async(url,options)=>{
  assert.equal(new URL(url).hostname,'m.douban.com');assert.equal(options.headers.Referer,'https://m.douban.com/movie/');
  assert.equal(new URL(url).pathname,'/rexxar/api/v2/movie/36296618');assert.equal(options.headers.Cookie,undefined);
  return Response.json({id:'36296618',title:'公开详情'});
 }});
 assert.equal(good.ok,true);
 const optional=await diagnoseSource('douban',snapshot,{DOUBAN_COOKIE:'bid=diagnostic-cookie'}, {fetchImpl:async(url,options)=>{
  assert.equal(options.headers.Cookie,'bid=diagnostic-cookie');return Response.json({id:'36296618',title:'公开详情'});
 }});
 assert.equal(optional.ok,true);assert(!JSON.stringify(optional).includes('diagnostic-cookie'));
 for(const payload of [{banned:true,id:'36296618',title:'blocked'},{id:'unexpected',title:'wrong item'},{subjects:{items:[]}},{id:'36296618',title:''}]) {
  assert.equal((await diagnoseSource('douban',snapshot,{}, {fetchImpl:async()=>Response.json(payload)})).ok,false);
 }
 for(const [status,expected]of [[403,/公开接口.*拒绝/],[429,/频繁/]]) {
  const result=await diagnoseSource('douban',snapshot,{}, {fetchImpl:async()=>Response.json({error:'forbidden'},{status})});
  assert.equal(result.ok,false);assert.match(result.reason,expected);
  assert(!/Cookie|必须登录/.test(result.reason));
 }
 assert.equal((await diagnoseSource('douban',snapshot,{}, {fetchImpl:async()=>new Response('<html>captcha</html>')})).ok,false);
});

test('an anonymous-search rejection cannot mark a reachable Douban detail endpoint offline',async()=>{
 const {diagnoseSource}=require('../app/src/main/assets/nodejs-project/app-outbound-diagnostics.js');
 const seen=[];
 const result=await diagnoseSource('douban',{config:{...config,sources:['douban']}},{},{fetchImpl:async(url)=>{
  const path=new URL(url).pathname;seen.push(path);
  if(path.endsWith('/search'))return Response.json({code:103,msg:'need_login'},{status:403});
  return Response.json({id:36296618,title:'公开详情'});
 }});
 assert.equal(result.ok,true);assert.deepEqual(seen,['/rexxar/api/v2/movie/36296618']);
});


test('enhanced-direct TMDB diagnostics use configured keys and distinguish missing from rejected credentials',async()=>{
 const {diagnoseSource}=require('../app/src/main/assets/nodejs-project/app-outbound-diagnostics.js');
 const snapshot={config:{...config,sources:['tmdb']}};
 for(const [key,status,ok,missing] of [['',401,true,true],['fixture-key',200,true,false],['rejected-key',401,false,false]]) {
  const result=await diagnoseSource('tmdb',snapshot,{TMDB_API_KEY:key},{fetchImpl:async url=>{
   assert.equal(new URL(url).searchParams.get('api_key'),key || null);
   return Response.json(status===200?{images:{}}:{status_code:7},{status});
  }});
  assert.equal(result.ok,ok);assert.equal(result.configurationRequired===true,missing);
  if(key)assert(!JSON.stringify(result).includes(key));
 }
});

test('explicit core inheritance suppresses an old enhanced choice without disabling other sources',()=>{
 const snapshot={config:{enabled:true,sources:['bahamut','tmdb'],proxy:{enabled:true,rules:{bahamut:'inherit'}}}};
 assert.equal(eligible(new URL('https://api.gamer.com.tw/x'),snapshot,{}),false);
 assert.equal(eligible(new URL('https://api.tmdb.org/x'),snapshot,{}),true);
});

test('core Agent keeps manual redirects, cookies, gzip, cancellation and failed DNS lookups', () => fixture(async ({endpoint, seen}) => {
  const { Agent } = require('../app/src/main/assets/nodejs-project/node_modules/undici');
  const dispatcher = new Agent({connect:{lookup(host, options, callback) {
    if (host !== 'pinned.invalid') return callback(Object.assign(new Error('lookup denied'), {code:'ENOTFOUND'}));
    if (options.all) callback(null, [{address:'127.0.0.1',family:4}]);
    else callback(null, '127.0.0.1', 4);
  }}});
  const base = endpoint.replace('127.0.0.1', 'pinned.invalid');
  try {
    const redirect = await fetch(base + '/redirect307', {method:'POST', body:'once', dispatcher, redirect:'manual'});
    assert.equal(redirect.status, 307);
    assert.equal(redirect.headers.get('location'), 'https://api.tmdb.org/final');
    await redirect.text();
    const response = await fetch(new URL(base + '/gzip'), {method:'POST', body:'弹幕', dispatcher});
    assert.equal(response.headers.getSetCookie().length, 2);
    assert.equal((await response.json()).body, '弹幕');
    const controller = new AbortController();
    const slow = await fetch(base + '/slow', {dispatcher, signal:controller.signal});
    const reading = slow.text();
    controller.abort();
    await assert.rejects(reading, {name:'AbortError'});
    await assert.rejects(fetch(base.replace('pinned.', 'denied.'), {dispatcher}), error => error.cause?.code === 'ENOTFOUND');
    assert.deepEqual(seen.map(row => row.body), ['once', '弹幕', '']);
  } finally {
    await dispatcher.destroy();
  }
}));
