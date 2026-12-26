export function initKitFinder(finder: HTMLElement) {
  const form = finder.querySelector<HTMLFormElement>('[data-finder-form]')!;
  const questions = Array.from(form.querySelectorAll<HTMLFieldSetElement>('[data-question]'));
  const results = Array.from(finder.querySelectorAll<HTMLElement>('[data-finder-result]'));
  const progress = Array.from(finder.querySelectorAll<HTMLElement>('[data-progress-step]'));
  const caption = form.querySelector<HTMLElement>('[data-step-caption]')!;
  const nextLabel = form.querySelector<HTMLElement>('[data-finder-next] span')!;
  const back = form.querySelector<HTMLButtonElement>('[data-finder-back]')!;
  const resultActions = finder.querySelector<HTMLElement>('[data-result-actions]')!;
  const edit = resultActions.querySelector<HTMLButtonElement>('[data-edit-answers]')!;
  const restart = resultActions.querySelector<HTMLButtonElement>('[data-start-over]')!;

  const trail = ['business'];

  function showQuestion(moveFocus = true) {
    const key = trail[trail.length - 1];
    const active = questions.find((question) => question.dataset.question === key)!;

    form.hidden = false;
    resultActions.hidden = true;
    for (const result of results) result.hidden = true;

    for (const question of questions) {
      question.hidden = question !== active;
      question.disabled = question !== active;
    }
    for (const [index, item] of progress.entries()) {
      if (index === trail.length - 1) item.setAttribute('aria-current', 'step');
      else item.removeAttribute('aria-current');
    }
    caption.textContent = `Question ${trail.length} of ${progress.length}`;
    nextLabel.textContent = trail.length === progress.length ? 'See my kit' : 'Continue';
    back.hidden = trail.length === 1;
    if (moveFocus) active.querySelector('legend')?.focus();
  }

  form.addEventListener('submit', (event) => {
    event.preventDefault();
    const answer = form.querySelector<HTMLInputElement>('fieldset:not([disabled]) input:checked');
    if (!answer) return;
    if (trail.length < progress.length) {
      trail.push(answer.value);
      showQuestion();
      return;
    }

    const kit = trail[trail.length - 1];
    const result = results.find((entry) => entry.dataset.finderResult === kit)!;
    result.querySelector<HTMLElement>('[data-result-reason]')!.textContent = answer.dataset.reason ?? '';
    const task = result.querySelector<HTMLElement>('[data-result-task]')!;
    const example = result.querySelector<HTMLAnchorElement>('[data-result-example]')!;
    const label = example.querySelector<HTMLElement>('[data-default-label]')!;
    task.textContent = answer.dataset.firstTask ?? task.dataset.defaultTask ?? '';
    example.href = answer.dataset.exampleHref ?? example.dataset.defaultHref ?? '/workflows/';
    label.textContent = answer.dataset.exampleLabel ?? label.dataset.defaultLabel ?? '';
    form.hidden = true;
    result.hidden = false;
    resultActions.hidden = false;
    for (const item of progress) item.removeAttribute('aria-current');
    result.querySelector('h2')?.focus();
  });

  back.addEventListener('click', () => {
    if (trail.length <= 1) return;
    trail.pop();
    showQuestion();
  });
  edit.addEventListener('click', () => showQuestion());
  restart.addEventListener('click', () => {
    form.reset();
    trail.splice(1);
    showQuestion();
  });

  showQuestion(false);
  finder.hidden = false;
}
