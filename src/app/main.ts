/*
 * Appli de sauvegarde. Un écran par étape, une action principale par écran :
 * accueil (SSD), analyse de la carte, rangement, copie, résultat.
 *
 * La poignée de la carte n'est gardée que dans une ReadOnlySource.
 */
import '../ui/base.css';
import './app.css';
import { formatBytes, formatDuration, isValidIsoDate, mostFrequentCaptureDate, todayIso } from '../core';
import {
  defaultLimits,
  destinationProblem,
  foldersOverlap,
  nearbyInterventions,
  prepareImport,
  resolveTarget,
  runImport,
  shortInterventionName,
  type ExistingIntervention,
  type ImportReport,
  type ImportTarget,
  type PreparedImport,
} from '../import';
import {
  canPickDirectory,
  ensureAccess,
  loadHandle,
  pickDirectory,
  queryAccess,
  registerServiceWorker,
  requestNotificationPermission,
  saveHandle,
  ScreenWakeLock,
  signalFinished,
  vibrate,
  VIBRATION,
} from '../platform';
import { FsaDirectoryBackend, ReadOnlySource, toStorageError } from '../storage';
import { $, h, render } from '../ui/dom';

const SSD_KEY = 'appli-ssd';
const SOURCES_KEY = 'esam-sources';
const DEFAULT_SOURCES = ['Drone M30T'];

const app = $('#app');
/** Limites d'écriture apprises : gardées d'une carte à l'autre tant que la page est ouverte. */
const limits = defaultLimits();
let ssd: { handle: FileSystemDirectoryHandle; backend: FsaDirectoryBackend } | null = null;

function show(title: string, ...children: Parameters<typeof render>[1][]): void {
  render(app, h('h1', { tabindex: '-1' }, title), ...children);
  window.scrollTo(0, 0);
  $('h1', app).focus({ preventScroll: true }); // annonce l'écran aux lecteurs d'écran
}

function button(label: string, onclick: () => void, kind: 'primary' | 'danger' | '' = ''): HTMLButtonElement {
  return h('button', { type: 'button', class: kind ? `btn btn-${kind}` : 'btn', onclick }, label);
}

function status(kind: 'ok' | 'warn' | 'error', text: string): HTMLElement {
  return h('p', { class: `status status-${kind}`, role: kind === 'ok' ? 'status' : 'alert' }, text);
}

/** « 1 fichier », « 12 fichiers ». */
function files(n: number): string {
  return `${n} fichier${n > 1 ? 's' : ''}`;
}

/** Message pour l'écran, ou null si l'utilisateur a simplement fermé le sélecteur. */
function pickError(error: unknown): string | null {
  const mapped = toStorageError(error);
  return mapped.code === 'aborted' ? null : mapped.userMessage;
}

// ---------------------------------------------------------------- accueil : SSD

async function home(message: string | null = null): Promise<void> {
  const alert = message ? status('error', message) : null;
  const footer = h('p', { class: 'muted footer' }, h('a', { href: `${import.meta.env.BASE_URL}test/` }, 'Page de test du matériel'), ` - version ${__BUILD_ID__}`);
  if (!canPickDirectory()) {
    show('ESAM Sauvegarde', status('error', "Ce navigateur ne sait pas ouvrir une carte ou un SSD. Ouvrez cette page dans Google Chrome (pas Brave)."), footer);
    return;
  }
  if (ssd) {
    show(
      'ESAM Sauvegarde',
      alert,
      status('ok', `SSD prêt : « ${ssd.handle.name} »`),
      h('p', {}, 'Branchez la carte à sauvegarder, puis choisissez-la.'),
      button('Choisir la carte', () => void chooseCard(), 'primary'),
      button('Changer de SSD', () => void chooseSsd()),
      footer,
    );
    return;
  }
  const saved = await loadHandle(SSD_KEY).catch(() => null);
  if (saved && message === null && (await queryAccess(saved, 'readwrite').catch(() => 'denied')) === 'granted') {
    const problem = await connectSsd(saved);
    return home(problem);
  }
  show(
    'ESAM Sauvegarde',
    alert,
    h('p', {}, 'Branchez le SSD au téléphone.'),
    saved ? button(`Utiliser le SSD « ${saved.name} »`, () => void reuseSsd(saved), 'primary') : button('Choisir le SSD', () => void chooseSsd(), 'primary'),
    saved ? button('Choisir un autre SSD', () => void chooseSsd()) : null,
    footer,
  );
}

/** Contrôle le dossier avant tout usage en écriture. Renvoie un message en cas de refus. */
async function connectSsd(handle: FileSystemDirectoryHandle): Promise<string | null> {
  ssd = null;
  try {
    const problem = await destinationProblem(new ReadOnlySource(handle));
    if (problem) return problem;
  } catch (error) {
    return toStorageError(error).code === 'permission' ? "Autorisez l'accès au SSD puis réessayez." : 'Le SSD ne répond pas. Vérifiez le branchement, puis choisissez-le à nouveau.';
  }
  ssd = { handle, backend: new FsaDirectoryBackend(handle) };
  await saveHandle(SSD_KEY, handle).catch(() => undefined);
  return null;
}

async function reuseSsd(handle: FileSystemDirectoryHandle): Promise<void> {
  const granted = await ensureAccess(handle, 'readwrite').catch(() => false);
  await home(granted ? await connectSsd(handle) : "L'accès au SSD n'a pas été autorisé. Réessayez et acceptez la demande du téléphone, ou choisissez à nouveau le SSD.");
}

async function chooseSsd(): Promise<void> {
  try {
    const { handle } = await pickDirectory('readwrite', 'esam-ssd');
    await home(await connectSsd(handle));
  } catch (error) {
    await home(pickError(error));
  }
}

// ---------------------------------------------------------------- carte : analyse

async function chooseCard(): Promise<void> {
  if (!ssd) return home();
  let source: ReadOnlySource;
  try {
    const { handle } = await pickDirectory('read', 'esam-carte');
    if (await foldersOverlap(handle, ssd.handle)) {
      return await home('Vous avez choisi le SSD à la place de la carte. Choisissez la carte.');
    }
    source = new ReadOnlySource(handle);
  } catch (error) {
    return home(pickError(error));
  }
  await analyse(source, null);
}

/** `target` : dossier déjà choisi, quand on relance une sauvegarde incomplète. */
async function analyse(source: ReadOnlySource, target: ImportTarget | null): Promise<void> {
  if (!ssd) return home();
  const counter = h('p', { class: 'big' }, '0 fichier');
  show('Analyse de la carte', h('p', {}, `Lecture de « ${source.label} ». Ne débranchez rien.`), counter);
  let prepared: PreparedImport;
  try {
    prepared = await prepareImport(source, ssd.backend, new Date(), (n, bytes) => {
      counter.textContent = `${files(n)}, ${formatBytes(bytes)}`;
    });
  } catch (error) {
    ssd = null; // on ne sait pas quel support a lâché : le SSD sera recontrôlé
    return home(toStorageError(error).userMessage);
  }
  const { scan, plan } = prepared;
  if (scan.files.length === 0 && scan.unreadable.length === 0) return home(`Aucun fichier sur « ${source.label} ». Vérifiez que c'est la bonne carte.`);
  if (plan.nothingNew) return nothingToCopy(source, prepared);
  if (target) return copy(source, prepared, target);
  sortScreen(source, prepared);
}

function unreadableList(paths: readonly string[]): HTMLElement | null {
  if (paths.length === 0) return null;
  return h('details', { class: 'card' }, h('summary', {}, `Illisibles sur la carte : ${paths.length}`), h('ul', { class: 'file-list' }, ...paths.map((p) => h('li', {}, p))));
}

function nothingToCopy(source: ReadOnlySource, { scan }: PreparedImport): void {
  vibrate(VIBRATION.nothingNew);
  const ok = scan.unreadable.length === 0;
  show(
    ok ? 'Rien de nouveau' : 'Carte en partie illisible',
    ok
      ? status('ok', `Les ${files(scan.files.length)} de « ${source.label} » sont déjà sur le SSD.`)
      : status('error', 'Une partie de la carte ne se lit pas. Ne la formatez pas. Nettoyez ses contacts, rebranchez-la puis réessayez.'),
    unreadableList(scan.unreadable),
    doNotFormat(ok),
    button('Terminer', () => void home(), 'primary'),
    ok ? null : button('Réessayer', () => void analyse(source, null)),
  );
}

// ---------------------------------------------------------------- rangement

function readSources(): string[] {
  try {
    const value: unknown = JSON.parse(localStorage.getItem(SOURCES_KEY) ?? '[]');
    if (Array.isArray(value) && value.length > 0) return value.map(String);
  } catch {
    // Mémoire illisible : on repart de la liste par défaut.
  }
  return DEFAULT_SOURCES;
}

function rememberSource(name: string): void {
  if (name.trim() === '' || /à renommer$/.test(name)) return;
  try {
    localStorage.setItem(SOURCES_KEY, JSON.stringify([name, ...readSources().filter((s) => s !== name)].slice(0, 6)));
  } catch {
    // Sans conséquence : seulement un raccourci de saisie.
  }
}

function field(label: string, attrs: Record<string, string>): { el: HTMLElement; input: HTMLInputElement } {
  const input = h('input', { type: 'text', autocomplete: 'off', ...attrs });
  return { el: h('label', { class: 'field' }, label, input), input };
}

function sortScreen(source: ReadOnlySource, prepared: PreparedImport): void {
  const backend = ssd?.backend;
  if (!backend) return void home();
  const { plan, scan } = prepared;
  const now = new Date();
  const toCopy = plan.files.filter((f) => f.decision !== 'skip-quick').map((f) => f.candidate);

  const date = field('Date', { type: 'date', value: mostFrequentCaptureDate(toCopy.map((f) => f.mtime), now), max: todayIso(now) });
  const animals = field('Animal ou animaux', { placeholder: 'Dolly et Max', autocapitalize: 'words' });
  const place = field('Lieu', { placeholder: 'Mont Granier', autocapitalize: 'words' });
  const device = field('Appareil ou prénom', { placeholder: 'Drone M30T, Kévin...', autocapitalize: 'words' });
  const naming = h('div', { class: 'choices' }, animals.el, place.el);
  const nearby = h('div', { class: 'choices' });
  const preview = h('p', { class: 'path' });
  const start = button('Lancer la sauvegarde', () => void launch(), 'primary');
  const problem = h('div', {});
  let existing: ExistingIntervention | null = null;

  const input = () => ({ date: date.input.value, animals: animals.input.value, place: place.input.value, source: device.input.value, existing });

  let previewRun = 0;
  async function refreshPreview(): Promise<void> {
    const run = ++previewRun;
    naming.hidden = existing !== null;
    start.disabled = !isValidIsoDate(date.input.value);
    if (start.disabled) return void (preview.textContent = 'Choisissez une date.');
    const target = await resolveTarget(backend as FsaDirectoryBackend, input()).catch(() => null);
    if (run === previewRun) preview.textContent = target ? `${target.intervention} / ${target.source}` : 'Le SSD ne répond pas.';
  }

  let nearbyRun = 0;
  async function refreshNearby(): Promise<void> {
    const run = ++nearbyRun;
    existing = null;
    void refreshPreview();
    const found = isValidIsoDate(date.input.value) ? await nearbyInterventions(backend as FsaDirectoryBackend, date.input.value).catch(() => []) : [];
    if (run !== nearbyRun) return;
    const options: { label: string; value: ExistingIntervention | null }[] = [
      ...found.map((f) => ({ label: `${f.parsed.date} ${shortInterventionName(f.name)}`, value: f })),
      { label: 'Nouvelle intervention', value: null },
    ];
    const buttons = options.map((option) => {
      const el = button(option.label, () => {
        existing = option.value;
        buttons.forEach((b) => b.setAttribute('aria-pressed', String(b === el)));
        void refreshPreview();
      });
      el.setAttribute('aria-pressed', String(option.value === null));
      return el;
    });
    render(nearby, ...(found.length > 0 ? [h('p', {}, 'Ranger avec une intervention récente ?'), ...buttons] : []));
  }

  async function launch(): Promise<void> {
    start.disabled = true;
    void requestNotificationPermission().catch(() => undefined); // pendant l'appui, sinon Chrome refuse
    try {
      const target = await resolveTarget(backend as FsaDirectoryBackend, input());
      rememberSource(target.source);
      await copy(source, prepared, target);
    } catch (error) {
      start.disabled = false;
      render(problem, status('error', toStorageError(error).userMessage));
    }
  }

  date.input.addEventListener('change', () => void refreshNearby());
  for (const { input: el } of [animals, place, device]) el.addEventListener('input', () => void refreshPreview());

  const known = plan.summary['skip-quick'].count;
  show(
    'Où ranger ?',
    h('p', {}, `${files(toCopy.length)} à copier, ${formatBytes(plan.summary.bytesToRead)}.${known > 0 ? ` ${files(known)} déjà sur le SSD.` : ''}`),
    prepared.warning ? status('warn', prepared.warning) : null,
    scan.unreadable.length > 0 ? status('warn', 'Une partie de la carte ne se lit pas : ne la formatez pas.') : null,
    unreadableList(scan.unreadable),
    h('div', { class: 'card' }, date.el, nearby, naming),
    h(
      'div',
      { class: 'card' },
      device.el,
      h(
        'div',
        { class: 'chips' },
        ...readSources().map((name) =>
          button(name, () => {
            device.input.value = name;
            void refreshPreview();
          }),
        ),
      ),
    ),
    h('div', { class: 'card' }, h('p', { class: 'muted' }, 'Dossier sur le SSD (le téléphone ne sait pas le renommer ensuite) :'), preview),
    problem,
    start,
    button('Annuler', () => void home()),
  );
  void refreshNearby();
}

// ---------------------------------------------------------------- copie

async function copy(source: ReadOnlySource, prepared: PreparedImport, target: ImportTarget): Promise<void> {
  const backend = ssd?.backend;
  if (!backend) return home();
  // Deux sauvegardes en même temps (appli installée et onglet) se gêneraient sur le SSD.
  const run = (): Promise<void> => copyLocked(source, backend, prepared, target);
  if (!('locks' in navigator)) return run();
  await navigator.locks.request('esam-import', { ifAvailable: true }, async (lock) => {
    if (lock) return run();
    return home('Une sauvegarde est déjà en cours dans une autre fenêtre de Chrome.');
  });
}

async function copyLocked(source: ReadOnlySource, backend: FsaDirectoryBackend, prepared: PreparedImport, target: ImportTarget): Promise<void> {
  const controller = new AbortController();
  const percent = h('p', { class: 'big' }, '0 %');
  const bar = h('progress', { max: 1, value: 0, 'aria-label': 'Avancement de la sauvegarde' });
  const line = h('p', {}, 'Préparation...');
  const current = h('p', { class: 'muted path' });
  let armed = false;
  const stop = button('Arrêter', () => {
    if (!armed) {
      armed = true;
      stop.textContent = 'Appuyez encore pour arrêter';
      setTimeout(() => {
        armed = false;
        if (!controller.signal.aborted) stop.textContent = 'Arrêter';
      }, 4000);
      return;
    }
    controller.abort();
    stop.disabled = true;
    stop.textContent = 'Arrêt en cours...';
  }, 'danger');
  show('Sauvegarde en cours', status('warn', 'Ne débranchez rien et gardez cette page affichée.'), percent, bar, line, current, stop);

  const wakeLock = new ScreenWakeLock();
  const warnLeaving = (event: BeforeUnloadEvent): void => event.preventDefault();
  window.addEventListener('beforeunload', warnLeaving);
  await wakeLock.acquire();
  const started = performance.now();
  let lastPaint = 0;
  let report: ImportReport;
  try {
    report = await runImport({
      source,
      dest: backend,
      prepared,
      target,
      limits,
      signal: controller.signal,
      onProgress: (p) => {
        const t = performance.now();
        if (t - lastPaint < 200) return;
        lastPaint = t;
        const elapsed = t - started;
        const left = p.ratio > 0.01 && elapsed > 5000 ? `, encore ${formatDuration((elapsed * (1 - p.ratio)) / p.ratio)} environ` : '';
        percent.textContent = `${Math.floor(p.ratio * 100)} %`;
        bar.value = p.ratio;
        line.textContent = `Fichier ${p.fileNumber} sur ${p.fileCount}${left}`;
        current.textContent = `${p.phase === 'copy' ? 'Copie' : 'Vérification'} : ${p.fileName}`;
      },
    });
  } finally {
    window.removeEventListener('beforeunload', warnLeaving);
    await wakeLock.release();
  }
  resultScreen(source, report);
  const ok = report.status === 'complete';
  void signalFinished({
    title: ok ? 'Sauvegarde terminée' : 'Sauvegarde incomplète',
    body: ok ? `Copié et vérifié : ${files(report.copiedCount)}.` : 'Ouvrez l\'appli pour voir quoi faire.',
    vibration: ok ? VIBRATION.success : VIBRATION.error,
  });
}

// ---------------------------------------------------------------- résultat

function doNotFormat(complete: boolean): HTMLElement {
  return status(
    'warn',
    complete
      ? 'Ne formatez pas encore la carte : le SSD deviendrait la seule copie. Attendez que les médias soient aussi copiés ailleurs.'
      : 'Ne formatez pas la carte : elle contient des fichiers qui ne sont pas sauvegardés.',
  );
}

function resultScreen(source: ReadOnlySource, report: ImportReport): void {
  const complete = report.status === 'complete';
  const counts: [number, string][] = [
    [report.copiedCount, `${report.copiedCount > 1 ? 'copiés et vérifiés' : 'copié et vérifié'} (${formatBytes(report.copiedBytes)})`],
    [report.alreadySavedCount, 'déjà sur le SSD'],
    [report.failed.length, 'en échec'],
    [report.notProcessedCount, report.notProcessedCount > 1 ? 'pas encore copiés' : 'pas encore copié'],
  ];
  const headline = complete
    ? status('ok', 'Tous les fichiers de la carte sont sur le SSD.')
    : status('error', report.stopReason ?? (report.status === 'cancelled' ? 'Sauvegarde arrêtée : tout n\'est pas copié.' : 'Certains fichiers ne sont pas sauvegardés. Relancez la sauvegarde.'));
  show(
    complete ? 'Sauvegarde terminée' : 'Sauvegarde incomplète',
    headline,
    h('div', { class: 'card' }, h('dl', { class: 'counts' }, ...counts.filter(([n]) => n > 0).flatMap(([n, text]) => [h('dt', {}, String(n)), h('dd', {}, text)])), h('p', { class: 'path' }, `${report.target.intervention} / ${report.target.source}`)),
    report.splitCount > 0
      ? status('warn', `${files(report.splitCount)} en morceaux, car trop gros pour le téléphone. Rien ne manque : le mode d'emploi pour les recoller sur un ordinateur est dans le dossier.`)
      : null,
    ...report.warnings.map((w) => status('warn', w)),
    report.failed.length > 0
      ? h('details', { class: 'card', open: true }, h('summary', {}, `En échec : ${report.failed.length}`), h('ul', { class: 'file-list' }, ...report.failed.map((f) => h('li', {}, `${f.path} : ${f.reason}`))))
      : null,
    unreadableList(report.unreadable),
    doNotFormat(complete),
    complete ? button('Sauvegarder une autre carte', () => void home(), 'primary') : button('Relancer la sauvegarde', () => void analyse(source, report.target), 'primary'),
    complete ? null : button("Retour à l'accueil", () => void leave()),
  );
}

/** Après un incident, le SSD est recontrôlé avant de servir à nouveau. */
async function leave(): Promise<void> {
  const problem = ssd ? await connectSsd(ssd.handle) : null;
  await home(problem);
}

void registerServiceWorker();
void home();
