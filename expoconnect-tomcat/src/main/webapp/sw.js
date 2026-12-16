// ExpoConnect service worker: an offline copy of the pages for weak venue Wi-Fi (spec 18) and Web Push (spec 10.1).
// Network first, always: online you get the latest pages; offline the last copy of the page is shown. (Data comes from
// the API as form posts, which browsers don't keep offline.) Paths are relative to where the pages are.
const PAGES = 'expo-pages-v3';

self.addEventListener('install', () => self.skipWaiting());
self.addEventListener('activate', e => e.waitUntil((async () => {
  for (const key of await caches.keys()) {
    if (key.startsWith('expo-pages-') && key !== PAGES) await caches.delete(key);
  }
  await self.clients.claim();
})()));

self.addEventListener('fetch', e => {
  const req = e.request;
  if (req.method !== 'GET') return;
  const url = new URL(req.url);
  if (url.origin !== location.origin || url.pathname.endsWith('.jsp')) return;
  e.respondWith((async () => {
    try {
      const res = await fetch(req, { cache: 'no-cache' });
      if (res.ok && (res.type === 'basic' || res.type === 'default')) {
        const copy = res.clone();
        caches.open(PAGES).then(c => c.put(req, copy)).catch(() => {});
      }
      return res;
    } catch (err) {
      const cached = await caches.match(req, { ignoreVary: true, ignoreSearch: req.mode === 'navigate' });
      if (cached) return cached;
      if (req.mode === 'navigate') {
        const home = await caches.match(new URL('home.html', self.registration.scope).href);
        if (home) return home;
      }
      throw err;
    }
  })());
});

// Web Push: the push carries no data (the service worker can't see the sign-in token): a short note that something new
// is waiting; the page shows what it is.
self.addEventListener('push', e => {
  e.waitUntil(self.registration.showNotification('ExpoConnect', {
    body: 'You have a new notification', tag: 'expo',
    icon: new URL('assets/small-logo.png', self.registration.scope).href,
    badge: new URL('assets/small-logo.png', self.registration.scope).href,
    data: { url: new URL('home.html', self.registration.scope).href },
  }));
});

self.addEventListener('notificationclick', e => {
  e.notification.close();
  e.waitUntil((async () => {
    const all = await self.clients.matchAll({ type: 'window', includeUncontrolled: true });
    const open = all.find(c => new URL(c.url).origin === location.origin);
    if (open) { await open.focus(); return; }
    await self.clients.openWindow(e.notification.data?.url || new URL('home.html', self.registration.scope).href);
  })());
});
