/*
 * Service worker ESAM Sauvegarde, écrit à la main (pas de plugin).
 *
 * - Installation : précache de la coquille (pages, fichiers du build listés dans
 *   precache.json, généré par vite.config.ts, et fichiers de public/).
 * - Navigation : réseau d'abord, repli sur le cache hors réseau ou si le réseau met
 *   plus de 3 s à répondre (réseau très faible en montagne). La page reçue du réseau
 *   n'est pas mise en cache : elle peut venir d'un build plus récent dont les fichiers
 *   ne sont pas dans ce cache-ci. Seul le précache, cohérent, sert hors réseau.
 * - Fichiers hashés (assets/) : cache d'abord.
 * - Autres fichiers du site : réseau d'abord, repli sur le cache.
 * La version vient du paramètre ?v= de l'URL d'enregistrement (identifiant du build) :
 * chaque build donne un nouveau cache, les anciens sont supprimés à l'activation.
 */

const VERSION = new URL(self.location.href).searchParams.get('v') || 'dev';
const PREFIX = 'esam-backup-';
const CACHE = `${PREFIX}${VERSION}`;
const SCOPE = self.registration.scope; // se termine par "/", ex. https://julok35.github.io/esam-backup/
const ASSETS = new URL('assets/', SCOPE).href;

self.addEventListener('install', (event) => {
  event.waitUntil(
    (async () => {
      const cache = await caches.open(CACHE);
      // Liste ou fichier manquant : l'installation échoue et l'ancienne version, complète,
      // reste en service. Le navigateur réessaiera à la prochaine ouverture.
      const response = await fetch(new URL('precache.json', SCOPE), { cache: 'no-store' });
      if (!response.ok) throw new Error(`precache.json : ${response.status}`);
      const files = await response.json();
      const urls = [...new Set(['./', ...files].map((path) => new URL(path, SCOPE).href))];
      // cache: 'reload' : sans cela, le cache HTTP (10 min sur GitHub Pages) peut fournir
      // la page de l'ancien build, qui réclame des fichiers absents du nouveau cache.
      await cache.addAll(urls.map((url) => new Request(url, { cache: 'reload' })));
      await self.skipWaiting();
    })(),
  );
});

self.addEventListener('activate', (event) => {
  event.waitUntil(
    (async () => {
      const keys = await caches.keys();
      await Promise.all(keys.filter((key) => key.startsWith(PREFIX) && key !== CACHE).map((key) => caches.delete(key)));
      await self.clients.claim();
    })(),
  );
});

// ignoreVary : un en-tête « Vary: Origin » du serveur ferait ignorer un fichier pourtant en cache.
const MATCH = { ignoreVary: true };
const NETWORK_TIMEOUT_MS = 3000;

function fetchWithTimeout(request) {
  return new Promise((resolve, reject) => {
    const timer = setTimeout(() => reject(new Error('réseau trop lent')), NETWORK_TIMEOUT_MS);
    fetch(request).then(resolve, reject).finally(() => clearTimeout(timer));
  });
}

async function networkFirst(request, { fallbackUrl, store }) {
  const cache = await caches.open(CACHE);
  const cached = (await cache.match(request, { ...MATCH, ignoreSearch: true })) || (fallbackUrl && (await cache.match(fallbackUrl, MATCH)));
  // Rien en cache : on laisse au réseau tout le temps qu'il lui faut.
  if (!cached) return fetch(request);
  try {
    const response = await fetchWithTimeout(request);
    if (store && response.ok) await cache.put(request, response.clone());
    return response;
  } catch {
    return cached;
  }
}

async function cacheFirst(request) {
  const cache = await caches.open(CACHE);
  const cached = await cache.match(request, MATCH);
  if (cached) return cached;
  const response = await fetch(request);
  if (response.ok) await cache.put(request, response.clone());
  return response;
}

function navigationFallback(url) {
  // Pages du multipage : "test/" a sa propre page en cache, sinon l'accueil.
  let path = url.pathname;
  if (!path.endsWith('/')) path = /\.[a-z0-9]+$/i.test(path) ? path.replace(/[^/]*$/, '') : `${path}/`;
  const candidate = new URL(path, url.origin).href;
  return candidate.startsWith(SCOPE) && candidate !== SCOPE ? candidate : SCOPE;
}

self.addEventListener('fetch', (event) => {
  const { request } = event;
  if (request.method !== 'GET') return;
  const url = new URL(request.url);
  if (url.origin !== self.location.origin || !request.url.startsWith(SCOPE)) return;

  if (request.mode === 'navigate') {
    event.respondWith(
      networkFirst(request, { fallbackUrl: navigationFallback(url), store: false }).catch(async () => (await caches.match(SCOPE, MATCH)) || Response.error()),
    );
  } else if (request.url.startsWith(ASSETS)) {
    event.respondWith(cacheFirst(request));
  } else {
    event.respondWith(networkFirst(request, { store: true }));
  }
});

// Notification de fin de traitement : un appui ramène l'appli au premier plan.
self.addEventListener('notificationclick', (event) => {
  event.notification.close();
  event.waitUntil(
    (async () => {
      const windows = await self.clients.matchAll({ type: 'window', includeUncontrolled: true });
      const existing = windows.find((client) => client.url.startsWith(SCOPE));
      if (existing) return existing.focus();
      return self.clients.openWindow(SCOPE);
    })(),
  );
});
