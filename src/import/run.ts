/*
 * Sauvegarde complète d'une carte. Chaque fichier de la carte finit dans une seule
 * catégorie : copié et vérifié, déjà sauvegardé, en échec, ou non traité. Le résultat
 * n'est « complete » que si les deux dernières sont vides.
 */
import {
  addEntry,
  cardFingerprint,
  nameKey,
  partName,
  planImport,
  ROOT_FOLDER,
  storedPaths,
  systemPath,
  verifyConsistency,
  type ImportCandidate,
  type ImportPlan,
  type IndexEntry,
  type MediaIndex,
} from '../core';
import { joinPath, type ReadableStorage, type StorageBackend } from '../storage';
import { dropMissingEntries, fileStamp, loadIndex, saveIndex, writeText } from './index-store';
import { FatalImportError, ImportCancelled, saveFile, type WriteLimits } from './save-file';
import { scanCard, type CardScan } from './scan';
import type { ImportTarget } from './target';

export interface PreparedImport {
  scan: CardScan;
  index: MediaIndex;
  plan: ImportPlan;
  warning: string | null;
}

/** Parcourt la carte et décide quoi copier, sans rien écrire (sauf la trace d'un index abîmé). */
export async function prepareImport(source: ReadableStorage, dest: StorageBackend, now: Date, onProgress?: (files: number, bytes: number) => void): Promise<PreparedImport> {
  const scan = await scanCard(source, onProgress);
  const loaded = await loadIndex(dest, now);
  const index = await dropMissingEntries(dest, loaded.index, new Set(scan.files.map((f) => f.size)));
  return { scan, index, plan: planImport(index, scan.files), warning: loaded.warning };
}

export interface ImportProgress {
  phase: 'copy' | 'verify';
  fileName: string;
  /** Rang du fichier en cours, à partir de 1. */
  fileNumber: number;
  fileCount: number;
  /** Avancement de 0 à 1 : la copie et la vérification comptent pour moitié chacune. */
  ratio: number;
  /** Octets des fichiers terminés. */
  bytesDone: number;
  bytesTotal: number;
}

export interface FailedFile {
  path: string;
  reason: string;
  /** Détail technique, pour le journal. */
  detail: string;
}

export interface ImportReport {
  status: 'complete' | 'incomplete' | 'cancelled';
  startedAt: string;
  finishedAt: string;
  target: ImportTarget;
  copiedCount: number;
  copiedBytes: number;
  /** Fichiers enregistrés en morceaux, parmi les copiés. */
  splitCount: number;
  alreadySavedCount: number;
  failed: FailedFile[];
  /** Fichiers non tentés (arrêt demandé, support débranché, plus de place). */
  notProcessedCount: number;
  /** Dossiers et fichiers illisibles au parcours de la carte. */
  unreadable: string[];
  /** Pourquoi la sauvegarde s'est arrêtée avant la fin. */
  stopReason: string | null;
  /** Les médias sont en sécurité, mais quelque chose d'annexe a échoué. */
  warnings: string[];
}

export interface RunOptions {
  source: ReadableStorage;
  dest: StorageBackend;
  prepared: PreparedImport;
  target: ImportTarget;
  limits: WriteLimits;
  signal: AbortSignal;
  onProgress?: (progress: ImportProgress) => void;
  /** Horloge, remplaçable dans les tests. */
  now?: () => Date;
  /** Intervalle entre deux enregistrements de l'index pendant la copie. */
  saveIndexEveryMs?: number;
}

const SPLIT_README = 'LISEZ-MOI fichiers en morceaux.txt';
const SPLIT_README_TEXT = `Certains fichiers étaient trop gros pour être écrits en une fois par le téléphone.
Ils sont enregistrés en morceaux : nom.001, nom.002, nom.003...
Aucune donnée ne manque : les morceaux ont été vérifiés.

Pour retrouver le fichier d'origine sur un ordinateur :
- Windows : avec 7-Zip, clic droit sur le fichier .001, puis « Combiner les fichiers ».
- Mac ou Linux, dans un terminal : cat "DJI_0001.MP4".[0-9]* > "DJI_0001.MP4"

Gardez tous les morceaux tant que le fichier reconstitué n'a pas été ouvert et vérifié.
`;

export async function runImport(options: RunOptions): Promise<ImportReport> {
  const { source, dest, prepared, target, limits, signal } = options;
  const now = options.now ?? (() => new Date());
  const startedAt = now();
  let index = prepared.index;
  const todo = prepared.plan.files.filter((f) => f.decision !== 'skip-quick').map((f) => f.candidate);
  const bytesTotal = prepared.plan.summary.bytesToRead;
  const cardId = cardFingerprint({ volumeName: source.label, oldestFiles: prepared.scan.files }).id;

  const copied: IndexEntry[] = [];
  const failed: FailedFile[] = [];
  const warnings: string[] = [];
  let alreadySavedCount = prepared.plan.summary['skip-quick'].count;
  let notProcessedCount = 0;
  let stopReason: string | null = null;
  let cancelled = false;
  let bytesDone = 0;

  const relativeFolder = target.path.slice(ROOT_FOLDER.length + 1);
  const names = new Map<string, { name: string; size: number | null }>();
  const reserve = (name: string, size: number | null): void => void names.set(nameKey(name), { name, size });

  let lastSave = now().getTime();
  let position = 0;
  try {
    try {
      await dest.ensureDirectory(joinPath(...systemPath()));
      await dest.ensureDirectory(target.path);
      for (const entry of await dest.list(target.path)) {
        reserve(entry.name, entry.size);
        // « DJI_0001.MP4.001 » occupe aussi le nom « DJI_0001.MP4 ».
        const whole = entry.name.replace(/\.\d{3,}$/, '');
        if (whole !== entry.name && !names.has(nameKey(whole))) reserve(whole, null);
      }
    } catch {
      throw new FatalImportError('ssd-lost');
    }

    for (const file of todo) {
      const report = (phase: 'copy' | 'verify', bytes: number): void => {
        const work = bytesDone * 2 + bytes + (phase === 'verify' ? file.size : 0);
        options.onProgress?.({
          phase,
          fileName: file.name,
          fileNumber: position + 1,
          fileCount: todo.length,
          ratio: bytesTotal > 0 ? Math.min(1, work / (bytesTotal * 2)) : position / todo.length,
          bytesDone,
          bytesTotal,
        });
      };
      report('copy', 0);
      const outcome = await saveFile({ source, dest, folder: target.path, index: () => index, names, limits, signal, onProgress: report }, file);
      position += 1;
      bytesDone += file.size;
      if (outcome.status === 'failed') {
        failed.push({ path: file.relativePath, reason: outcome.reason, detail: outcome.detail });
        continue;
      }
      if (outcome.status === 'duplicate') {
        // Contenu déjà connu sous un autre nom ou une autre date.
        alreadySavedCount += 1;
        continue;
      }
      const entry = toEntry(file, outcome, `${relativeFolder}/${outcome.name}`, target, now(), cardId);
      index = addEntry(index, entry);
      reserve(outcome.name, outcome.parts === undefined ? file.size : null);
      for (let n = 1; n <= (outcome.parts ?? 0); n += 1) reserve(partName(outcome.name, n), null);
      if (outcome.adopted) alreadySavedCount += 1;
      else copied.push(entry);
      // Régulièrement, pour qu'une coupure ne fasse perdre que les dernières secondes.
      if (now().getTime() - lastSave >= (options.saveIndexEveryMs ?? 30_000)) {
        await saveIndex(dest, index).catch(() => undefined); // retenté à la fin
        lastSave = now().getTime();
      }
    }
  } catch (error) {
    notProcessedCount = todo.length - position;
    if (error instanceof ImportCancelled) cancelled = true;
    else if (error instanceof FatalImportError) stopReason = error.userMessage;
    else {
      stopReason = "La sauvegarde s'est arrêtée sur une erreur inattendue. Relancez-la : elle reprendra où elle en était.";
      failed.push({ path: todo[position]?.relativePath ?? '', reason: 'Erreur inattendue.', detail: String(error) });
      notProcessedCount = Math.max(0, notProcessedCount - 1);
    }
  }

  // Contrôle final : tout ce qui a été copié est bien listé sur le SSD, à la bonne taille.
  // SSD muet : ces fichiers ont déjà été relus et vérifiés un par un, ils restent comptés
  // comme copiés, mais la sauvegarde n'est pas annoncée complète.
  const lost = await findLost(dest, target.path, relativeFolder, copied).catch((): IndexEntry[] => {
    stopReason ??= new FatalImportError('ssd-lost').userMessage;
    return [];
  });
  if (lost.length > 0) {
    stopReason ??= 'Des fichiers copiés sont introuvables sur le SSD. Rebranchez le SSD puis relancez la sauvegarde.';
    index = { version: index.version, entries: index.entries.filter((e) => !lost.includes(e)) };
    for (const entry of lost) failed.push({ path: entry.name, reason: 'Introuvable sur le SSD au contrôle final.', detail: entry.path });
  }
  const kept = copied.filter((e) => !lost.includes(e));
  const splitCount = kept.filter((e) => e.parts !== undefined).length;

  const complete = !cancelled && stopReason === null && failed.length === 0 && notProcessedCount === 0 && prepared.scan.unreadable.length === 0;
  const report: ImportReport = {
    status: cancelled ? 'cancelled' : complete ? 'complete' : 'incomplete',
    startedAt: startedAt.toISOString(),
    finishedAt: now().toISOString(),
    target,
    copiedCount: kept.length,
    copiedBytes: kept.reduce((n, e) => n + e.size, 0),
    splitCount,
    alreadySavedCount,
    failed,
    notProcessedCount,
    unreadable: prepared.scan.unreadable,
    stopReason,
    warnings,
  };

  try {
    await saveIndex(dest, index);
  } catch {
    warnings.push("Le SSD n'a pas pu noter ce qui vient d'être sauvegardé : à la prochaine sauvegarde, ces fichiers seront peut-être relus ou copiés une seconde fois.");
  }
  try {
    if (splitCount > 0) await writeText(dest, joinPath(target.path, SPLIT_README), SPLIT_README_TEXT);
    const log = joinPath(...systemPath('journaux'), `${fileStamp(startedAt)} ${target.source}.json`);
    const writing = { partSize: limits.partSize, wholeMax: Number.isFinite(limits.wholeMax) ? limits.wholeMax : null };
    await writeText(dest, log, `${JSON.stringify({ ...report, writing }, null, 2)}\n`);
  } catch {
    warnings.push("Le journal de cette sauvegarde n'a pas pu être écrit sur le SSD.");
  }
  return report;
}

function toEntry(file: ImportCandidate, saved: { sha256: string; parts?: number }, path: string, target: ImportTarget, at: Date, cardId: string): IndexEntry {
  const entry: IndexEntry = {
    sha256: saved.sha256,
    size: file.size,
    name: file.name,
    mtime: file.mtime,
    path,
    source: target.source,
    intervention: target.intervention,
    importedAt: at.toISOString(),
    cardId,
  };
  if (saved.parts !== undefined) entry.parts = saved.parts;
  return entry;
}

/** Entrées copiées dont un fichier manque au SSD ou n'a pas la bonne taille totale. */
async function findLost(dest: ReadableStorage, folder: string, relativeFolder: string, copied: readonly IndexEntry[]): Promise<IndexEntry[]> {
  if (copied.length === 0) return [];
  const sizes = new Map((await dest.list(folder)).map((e) => [`${relativeFolder}/${e.name}`, e.size ?? -1]));
  const actual = copied.map((entry) => ({
    path: entry.path,
    size: storedPaths(entry).reduce((sum, path) => sum + (sizes.get(path) ?? Number.NaN), 0),
  }));
  const { sizeMismatches } = verifyConsistency(copied.map((e) => ({ path: e.path, size: e.size })), actual);
  const wrong = new Set(sizeMismatches.map((m) => m.path));
  return copied.filter((e) => wrong.has(e.path));
}
