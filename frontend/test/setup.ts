// JSDOM stellt die im Kalender verwendeten Media Queries nicht bereit.
Object.defineProperty(globalThis, 'matchMedia', {
  configurable: true,
  value: (media: string) => ({
    media,
    matches: false,
    addEventListener() {},
    removeEventListener() {}
  })
})

// JSDOM implementiert das Scrollen nicht und meldet sonst bei jedem Aufruf einen Fehler
Object.defineProperty(window, 'scrollTo', {
  configurable: true,
  writable: true,
  value: () => {}
})

// JSDOM kennt showModal und close des dialog-Elements nicht
HTMLDialogElement.prototype.showModal = function () {
  this.open = true
}
HTMLDialogElement.prototype.close = function () {
  this.open = false
}

// JSDOM zeichnet nicht und meldet sonst einen Fehler für das Funkenbild
HTMLCanvasElement.prototype.getContext = () => null
