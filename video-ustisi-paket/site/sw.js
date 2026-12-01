/* offline copy of the app. The version changes whenever index.html changes. */
const CACHE='vu-fcf3ca8ab8',OUTSIDE='vu-outside-1';
const LOCAL=["./", "index.html", "manifest.webmanifest", "icons/apple-touch-icon.png", "icons/icon-192.png", "icons/icon-512.png", "icons/maskable-192.png", "icons/maskable-512.png"];
const CDN=["https://cdn.jsdelivr.net/npm/lamejs@1.2.1/lame.min.js", "https://fonts.googleapis.com/css2?family=Noto+Naskh+Arabic:wght@400;700&family=Noto+Sans+Arabic:wght@400;500;700&family=Noto+Kufi+Arabic:wght@700&family=Scheherazade+New:wght@700&family=Lateef:wght@700&display=swap", "https://fonts.googleapis.com/css2?family=Plus+Jakarta+Sans:wght@400;500;700&family=Noto+Naskh+Arabic:wght@400;500;600;700&family=Scheherazade+New:wght@400;700&display=swap"];
const HOSTS=['cdn.jsdelivr.net','fonts.googleapis.com','fonts.gstatic.com'];
self.addEventListener('install',e=>e.waitUntil((async()=>{const c=await caches.open(CACHE);await c.addAll(LOCAL.map(u=>new Request(u,{cache:'reload'})));
 const o=await caches.open(OUTSIDE);await Promise.all(CDN.map(async u=>{try{await o.put(u,await fetch(u,{mode:'no-cors'}))}catch{}}));self.skipWaiting()})()));
self.addEventListener('activate',e=>e.waitUntil((async()=>{for(const k of await caches.keys())if(k.startsWith('vu-')&&k!==CACHE&&k!==OUTSIDE)await caches.delete(k);await self.clients.claim()})()));
self.addEventListener('fetch',e=>{const r=e.request;if(r.method!=='GET')return;const u=new URL(r.url);
 if(u.origin===location.origin){if(r.mode==='navigate'){e.respondWith(fetch(r).catch(async()=>(await caches.match('index.html'))||Response.error()));return}
  e.respondWith(caches.match(r).then(h=>h||fetch(r)));return}
 if(HOSTS.includes(u.hostname))e.respondWith(caches.match(r.url).then(h=>h||fetch(r).then(res=>{if(res.ok||res.type==='opaque'){const copy=res.clone();caches.open(OUTSIDE).then(c=>c.put(r.url,copy))}return res})))});
