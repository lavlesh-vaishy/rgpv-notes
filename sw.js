/* RGPV Notes service worker. Bump VERSION whenever content/*.json or index.html changes. */
const VERSION = "rgpv-notes-v21";
const CORE = ["./","./index.html","./manifest.json","./icons/icon-192.png","./icons/icon-512.png","./content/index.json"];
self.addEventListener("install",e=>{e.waitUntil(caches.open(VERSION).then(c=>c.addAll(CORE)).then(()=>self.skipWaiting()))});
self.addEventListener("activate",e=>{e.waitUntil(caches.keys().then(ks=>Promise.all(ks.filter(k=>k!==VERSION).map(k=>caches.delete(k)))).then(()=>self.clients.claim()))});
self.addEventListener("fetch",e=>{
  const u=new URL(e.request.url);
  if(e.request.method!=="GET") return;
  const sameOrigin=u.origin===location.origin;
  const cdn=/fonts\.(googleapis|gstatic)\.com|cdnjs\.cloudflare\.com|www\.gstatic\.com\/firebasejs/.test(u.href);
  if(!sameOrigin&&!cdn) return; // Firebase auth/firestore traffic goes straight to network
  if(sameOrigin){ // network-first so new content shows up immediately, cache as offline fallback
    e.respondWith(fetch(e.request).then(r=>{if(r.ok){const c=r.clone();caches.open(VERSION).then(x=>x.put(e.request,c))}return r}).catch(()=>caches.match(e.request,{ignoreSearch:true}).then(r=>r||caches.match("./index.html"))));
  } else { // CDN libs/fonts: cache-first
    e.respondWith(caches.match(e.request).then(r=>r||fetch(e.request).then(n=>{const c=n.clone();caches.open(VERSION).then(x=>x.put(e.request,c));return n})));
  }
});
