/* El push no contiene información operativa; la bandeja autenticada es la fuente de verdad. */
self.addEventListener('push', event => {
  event.waitUntil(self.registration.showNotification('Alarma de seguridad · SGI Comando', {
    body: 'Hay una alarma nueva por atender. Abra SGI Comando para verla.',
    tag: 'sgi-comando-alarm',
    renotify: true,
    requireInteraction: true
  }));
});

self.addEventListener('notificationclick', event => {
  event.notification.close();
  event.waitUntil((async () => {
    const windows = await clients.matchAll({type: 'window', includeUncontrolled: true});
    const existing = windows.find(client => client.url.startsWith(self.registration.scope));
    if (existing) {
      await existing.focus();
      existing.postMessage({type: 'SGI_ALARM_PUSH'});
    } else {
      await clients.openWindow(self.registration.scope);
    }
  })());
});
