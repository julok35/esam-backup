/*
 * Sauvegarde d'un fichier : lecture de la carte, empreinte et écriture en un seul
 * passage, puis relecture du SSD pour comparer les empreintes.
 *
 * - Le nom définitif est utilisé tout de suite (Chrome Android ne sait pas renommer).
 *   Rien n'apparaît sur le SSD avant close() : un doublon reconnu à la fin de la
 *   lecture est abandonné sans laisser de trace.
 * - Fichier refusé par le téléphone (1 Go en échec sur le S24 Ultra à l'étape 0) :
 *   second essai, puis enregistrement en morceaux de plus en plus petits,
 *   « nom.001 », « nom.002 »... Chaque morceau est un petit fichier pour Chrome.
 *   L'empreinte relue est celle des morceaux mis bout à bout, donc du fichier d'origine.
 */
import { findBySha, nameKey, partName, resolveFileNameCollision, type ImportCandidate, type MediaIndex } from '../core';
import { rechunk, StreamingSha256, streamChunks } from '../platform';
import { joinPath, StorageError, toStorageError, type ChunkWriter, type ReadableStorage, type StorageBackend } from '../storage';

const MIB = 1024 * 1024;

/** Limites d'écriture découvertes en cours de route, gardées d'une carte à l'autre. */
export interface WriteLimits {
  /** Au-delà de cette taille, un fichier est directement enregistré en morceaux. */
  wholeMax: number;
  /** Vrai une fois qu'un gros fichier a échoué deux fois : on n'insiste plus. */
  confirmed: boolean;
  partSize: number;
  /** En dessous, inutile de découper davantage. */
  readonly minPartSize: number;
  readonly chunkSize: number;
}

export function defaultLimits(): WriteLimits {
  return { wholeMax: Infinity, confirmed: false, partSize: 256 * MIB, minPartSize: 16 * MIB, chunkSize: 4 * MIB };
}

export type FatalKind = 'card-lost' | 'ssd-lost' | 'no-space';

const FATAL_MESSAGES: Record<FatalKind, string> = {
  'card-lost': 'La carte ne répond plus. Rebranchez-la puis relancez : la sauvegarde reprendra où elle en était.',
  'ssd-lost': 'Le SSD ne répond plus. Rebranchez-le puis relancez : la sauvegarde reprendra où elle en était.',
  'no-space': "Plus assez de place pour continuer. Libérez de la place sur le SSD (ou sur le téléphone), ou branchez un autre SSD, puis relancez.",
};

/** Inutile de tenter les fichiers suivants : la sauvegarde s'arrête. */
export class FatalImportError extends Error {
  readonly userMessage: string;
  constructor(readonly kind: FatalKind) {
    super(kind);
    this.name = 'FatalImportError';
    this.userMessage = FATAL_MESSAGES[kind];
  }
}

/** Arrêt demandé par l'utilisateur. */
export class ImportCancelled extends Error {}

type Side = 'card' | 'ssd' | 'verify';

class CopyFailure extends Error {
  constructor(
    readonly side: Side,
    readonly storage: StorageError,
    /** Morceaux déjà enregistrés au moment de l'échec. */
    readonly partsDone = 0,
  ) {
    super(`${side} : ${storage.message}`);
  }
}

export interface SaveContext {
  source: ReadableStorage;
  dest: StorageBackend;
  /** Dossier de destination, déjà créé. */
  folder: string;
  /** Index à jour, sans les fichiers disparus du SSD. */
  index: () => MediaIndex;
  /** Noms pris dans le dossier de destination : clé nameKey, valeur nom et taille. */
  names: Map<string, { name: string; size: number | null }>;
  limits: WriteLimits;
  signal: AbortSignal;
  onProgress: (phase: 'copy' | 'verify', bytes: number) => void;
}

export type SaveOutcome =
  /** `adopted` : copie conforme déjà présente mais oubliée par l'index (import interrompu). */
  | { status: 'saved'; name: string; sha256: string; parts?: number; adopted?: boolean }
  | { status: 'duplicate' }
  | { status: 'failed'; reason: string; detail: string };

/** Destination d'un flux : un fichier, ou une suite de morceaux. */
class Sink {
  readonly #open: (n: number) => Promise<ChunkWriter>;
  readonly #partSize: number;
  #writer: ChunkWriter | null = null;
  /** Morceaux ouverts jusqu'ici, le courant compris. */
  opened = 0;

  constructor(open: (n: number) => Promise<ChunkWriter>, partSize: number) {
    this.#open = open;
    this.#partSize = partSize;
  }

  async write(chunk: Uint8Array): Promise<void> {
    if (this.#writer && this.#writer.offset + chunk.byteLength > this.#partSize) await this.close();
    await this.start();
    await this.#writer?.write(chunk);
  }

  async start(): Promise<void> {
    if (this.#writer) return;
    const writer = await this.#open(this.opened + 1);
    this.opened += 1;
    this.#writer = writer;
  }

  async close(): Promise<void> {
    const writer = this.#writer;
    await writer?.close();
    this.#writer = null;
  }

  async abort(): Promise<void> {
    await this.#writer?.abort();
    this.#writer = null;
  }
}

async function guard<T>(side: Side, run: () => Promise<T>): Promise<T> {
  try {
    return await run();
  } catch (error) {
    throw error instanceof CopyFailure || error instanceof ImportCancelled ? error : new CopyFailure(side, toStorageError(error));
  }
}

function checkCancelled(ctx: SaveContext): void {
  if (ctx.signal.aborted) throw new ImportCancelled();
}

/** Empreinte d'une suite de fichiers lus bout à bout. */
async function hashFiles(ctx: SaveContext, storage: ReadableStorage, paths: readonly string[], side: Side, onBytes: (n: number) => void): Promise<{ sha256: string; bytes: number }> {
  const hash = await StreamingSha256.create();
  for (const path of paths) {
    const { stream } = await guard(side, () => storage.openRead(path));
    const chunks = streamChunks(stream);
    try {
      for (;;) {
        checkCancelled(ctx);
        const next = await guard(side, () => chunks.next());
        if (next.done) break;
        hash.update(next.value);
        onBytes(hash.bytes);
      }
    } finally {
      await chunks.return(undefined);
      await stream.cancel().catch(() => undefined);
    }
  }
  return { sha256: hash.digest(), bytes: hash.bytes };
}

async function attemptCopy(ctx: SaveContext, file: ImportCandidate, name: string, replaceEmpty: boolean, mode: 'whole' | 'parts'): Promise<SaveOutcome> {
  const { limits } = ctx;
  const pathOf = (n: number): string => joinPath(ctx.folder, mode === 'whole' ? name : partName(name, n));
  const sink = new Sink(
    (n) => ctx.dest.openWriter(pathOf(n), { ifExists: replaceEmpty && mode === 'whole' ? 'replace' : 'fail' }),
    mode === 'whole' ? Infinity : limits.partSize,
  );
  /** Efface ce que cet essai a écrit. Le SSD peut avoir disparu : au mieux. */
  const cleanUp = async (): Promise<void> => {
    await sink.abort();
    for (let n = 1; n <= sink.opened; n += 1) await ctx.dest.removeFile(pathOf(n)).catch(() => undefined);
  };

  let pending: Promise<void> = Promise.resolve();
  try {
    const hash = await StreamingSha256.create();
    const { stream } = await guard('card', () => ctx.source.openRead(file.relativePath));
    const native = streamChunks(stream);
    const chunks = rechunk(native, limits.chunkSize);
    try {
      for (;;) {
        checkCancelled(ctx);
        // Le morceau suivant est lu sur la carte pendant l'écriture du précédent.
        const next = await guard('card', () => chunks.next());
        await guard('ssd', () => pending);
        if (next.done) break;
        hash.update(next.value);
        ctx.onProgress('copy', hash.bytes);
        pending = sink.write(next.value);
        pending.catch(() => undefined); // relevé au prochain tour
      }
    } finally {
      await pending.catch(() => undefined);
      await chunks.return(undefined);
      await stream.cancel().catch(() => undefined);
    }
    if (hash.bytes !== file.size) {
      throw new CopyFailure('card', new StorageError('unknown', `${hash.bytes} octets lus sur ${file.size}`));
    }
    const sha256 = hash.digest();
    if (findBySha(ctx.index(), sha256).length > 0) {
      await cleanUp();
      return { status: 'duplicate' };
    }
    await guard('ssd', async () => {
      await sink.start(); // fichier de 0 octet : aucun morceau n'a ouvert la destination
      await sink.close();
    });

    const paths = Array.from({ length: sink.opened }, (_, i) => pathOf(i + 1));
    const copy = await hashFiles(ctx, ctx.dest, paths, 'verify', (n) => ctx.onProgress('verify', n));
    if (copy.sha256 !== sha256) throw new CopyFailure('verify', new StorageError('unknown', 'empreintes différentes'));
    return mode === 'whole' ? { status: 'saved', name, sha256 } : { status: 'saved', name, sha256, parts: sink.opened };
  } catch (error) {
    const partsDone = Math.max(0, sink.opened - 1);
    await cleanUp();
    if (error instanceof CopyFailure) throw new CopyFailure(error.side, error.storage, partsDone);
    throw error;
  }
}

/** Après un échec : si un support a disparu, inutile d'insister. */
async function probe(ctx: SaveContext): Promise<void> {
  await ctx.dest.list('').catch(() => {
    throw new FatalImportError('ssd-lost');
  });
  await ctx.source.list('').catch(() => {
    throw new FatalImportError('card-lost');
  });
}

const REASONS: Record<Side, string> = {
  card: 'Illisible sur la carte. Nettoyez les contacts de la carte puis réessayez.',
  ssd: "Le téléphone n'a pas réussi à l'écrire sur le SSD.",
  verify: "La copie n'était pas identique à l'original : elle a été effacée.",
};

/** Erreurs d'écriture qu'un fichier plus petit peut éviter. */
const SPLITTABLE = new Set<StorageError['code']>(['write-refused', 'no-space', 'unavailable', 'aborted', 'unknown']);

export async function saveFile(ctx: SaveContext, file: ImportCandidate): Promise<SaveOutcome> {
  const { limits, names } = ctx;
  const existing = names.get(nameKey(file.name));

  // Même nom et même taille dans le dossier : peut-être une copie terminée juste avant
  // une coupure, que l'index ne connaît pas encore. On compare avant de créer un « _2 ».
  if (existing && file.size > 0 && existing.size === file.size) {
    try {
      const original = await hashFiles(ctx, ctx.source, [file.relativePath], 'card', (n) => ctx.onProgress('copy', n));
      if (findBySha(ctx.index(), original.sha256).length > 0) return { status: 'duplicate' };
      const copy = await hashFiles(ctx, ctx.dest, [joinPath(ctx.folder, existing.name)], 'verify', (n) => ctx.onProgress('verify', n));
      if (copy.sha256 === original.sha256) return { status: 'saved', name: existing.name, sha256: copy.sha256, adopted: true };
    } catch (error) {
      if (!(error instanceof CopyFailure)) throw error;
      await probe(ctx); // sinon : copie normale, sous un nom libre
    }
  }

  // Un fichier vide portant ce nom est la trace d'une copie coupée net : le remplir ne
  // détruit rien. Tout autre fichier existant est laissé intact (suffixe _2, _3).
  const replaceEmpty = existing?.size === 0 && file.size > 0;
  const name = replaceEmpty ? existing.name : resolveFileNameCollision(file.name, [...names.values()].map((n) => n.name));

  let mode: 'whole' | 'parts' = 'whole';
  const splitFrom = (): void => {
    mode = 'parts';
    while (limits.partSize >= file.size && limits.partSize > limits.minPartSize) limits.partSize /= 2;
  };
  const splittable = file.size > limits.minPartSize;
  if (splittable && file.size > limits.wholeMax) splitFrom();

  for (let attempt = 1; ; attempt += 1) {
    checkCancelled(ctx);
    let failure: CopyFailure;
    try {
      return await attemptCopy(ctx, file, name, replaceEmpty, mode);
    } catch (error) {
      if (!(error instanceof CopyFailure)) throw error;
      failure = error;
    }
    checkCancelled(ctx);
    await probe(ctx);
    const failed: SaveOutcome = { status: 'failed', reason: REASONS[failure.side], detail: failure.message };
    const { code } = failure.storage;

    if (failure.side !== 'ssd' || !SPLITTABLE.has(code)) {
      if (attempt >= 2) return failed;
      continue;
    }
    if (mode === 'whole') {
      if (attempt === 1 && !limits.confirmed && code !== 'no-space') continue;
      if (splittable) {
        limits.wholeMax = Math.min(limits.wholeMax, file.size - 1);
        limits.confirmed = true;
        splitFrom();
        attempt = 0;
        continue;
      }
    } else if (limits.partSize > limits.minPartSize && !(code === 'no-space' && failure.partsDone > 0)) {
      limits.partSize = Math.max(limits.minPartSize, limits.partSize / 2);
      attempt = 0;
      continue;
    }
    if (code === 'no-space') throw new FatalImportError('no-space');
    if (mode === 'whole' && attempt < 2) continue;
    return failed;
  }
}
