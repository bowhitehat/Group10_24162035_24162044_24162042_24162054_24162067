/* Presentation only. Preserve every control node, listener, ID, value and media track. */
(() => {
  if (window.zoloAdaptiveLabelObserver) window.zoloAdaptiveLabelObserver.disconnect();
  const labels = new Map(zoloAdaptiveSource.map((source, i) => [source, zoloAdaptiveText[i]]));
  const translate = text => {
    const value = text.trim();
    if (labels.has(value)) return text.replace(value, labels.get(value));
    const count = value.match(/^(\d+) người trong cuộc gọi$/);
    return count ? zoloAdaptiveParticipants.replace('%1$s', count[1]) : text;
  };
  const update = () => {
    observer.disconnect();
    document.documentElement.lang = zoloAdaptiveLanguage;
    // Exclude peer names, avatars, participant captions, timer and all user content.
    document.querySelectorAll('#callStatusText, #waitingText, .controls, #enableSound, .self-preview figcaption')
      .forEach(element => {
        const walker = document.createTreeWalker(element, NodeFilter.SHOW_TEXT);
        let node;
        while ((node = walker.nextNode())) {
          const next = translate(node.nodeValue);
          if (next !== node.nodeValue) node.nodeValue = next;
        }
      });
    document.querySelectorAll('.call-shell [aria-label]').forEach(element => {
      const old = element.getAttribute('aria-label'), next = translate(old);
      if (next !== old) element.setAttribute('aria-label', next);
    });
    observer.observe(document.querySelector('.call-shell'), {subtree: true, childList: true, characterData: true});
  };
  const observer = new MutationObserver(update);
  window.zoloAdaptiveLabelObserver = observer;
  update();
})();
