/* Loaded only inside the Android app (injected by setup.mjs). The website is unaffected. */
document.addEventListener('click', async e => {
  if (!e.target.closest || !e.target.closest('#shareB')) return;
  e.preventDefault(); e.stopImmediatePropagation();
  const src = document.querySelector('#shotImg').src;
  try {
    const {uri} = await Capacitor.nativePromise('Filesystem', 'writeFile',
      {path: 'sk-vision.jpg', data: src.split(',')[1], directory: 'CACHE'});
    await Capacitor.nativePromise('Share', 'share', {title: 'SK Vision', files: [uri]});
  } catch (err) { console.warn('share', err); }
}, true);
