for (const block of document.querySelectorAll<HTMLElement>('[data-code-block]')) {
  const button = block.querySelector<HTMLButtonElement>('[data-copy]');
  const code = block.querySelector('code');
  const label = block.querySelector<HTMLElement>('[data-copy-label]');
  const status = block.querySelector<HTMLElement>('[data-copy-status]');
  if (!button || !code || !label || !status) continue;
  let reset: number | undefined;
  button.hidden = false;
  button.addEventListener('click', async () => {
    window.clearTimeout(reset);
    try {
      await navigator.clipboard.writeText(code.textContent ?? '');
      label.textContent = 'Copied';
      status.textContent = 'Command copied to clipboard.';
    } catch {
      const range = document.createRange();
      range.selectNodeContents(code);
      const selection = window.getSelection();
      selection?.removeAllRanges();
      selection?.addRange(range);
      label.textContent = 'Selected';
      status.textContent = 'Command selected. Use your device’s copy shortcut.';
    }
    reset = window.setTimeout(() => {
      label.textContent = 'Copy command';
      status.textContent = '';
    }, 2400);
  });
}

export {};
