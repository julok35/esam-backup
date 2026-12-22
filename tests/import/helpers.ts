import { type ImportReport, type RunOptions, defaultLimits, prepareImport, resolveTarget, runImport, type WriteLimits } from '../../src/import';
import { FsaDirectoryBackend, ReadOnlySource } from '../../src/storage';
import { FakeDirectoryHandle, FakeFileHandle, type FakeTree } from '../helpers/fake-fs';

export const NOW = new Date(2026, 9, 18, 15, 0, 0);
export const FOLDER = 'ESAM/01 - Secours/2026/2026-10-18 Dolly - Mont Granier/Drone M30T';
const INPUT = { date: '2026-10-18', animals: 'Dolly', place: 'Mont Granier', source: 'Drone M30T' };

/** Limites réduites à quelques octets, pour tester le découpage sans gros fichiers. */
export function tinyLimits(): WriteLimits {
  return { ...defaultLimits(), partSize: 16, minPartSize: 4, chunkSize: 2 };
}

export function makeCard(tree: FakeTree): FakeDirectoryHandle {
  return FakeDirectoryHandle.from('CARTE', tree);
}

export function makeSsd(tree: FakeTree = {}): FakeDirectoryHandle {
  return FakeDirectoryHandle.from('SSD', tree);
}

export async function backup(card: FakeDirectoryHandle, ssd: FakeDirectoryHandle, options: Partial<RunOptions> & { sourceName?: string } = {}): Promise<ImportReport> {
  const source = new ReadOnlySource(card.asHandle());
  const dest = new FsaDirectoryBackend(ssd.asHandle());
  const prepared = await prepareImport(source, dest, NOW);
  const target = await resolveTarget(dest, { ...INPUT, source: options.sourceName ?? INPUT.source });
  return runImport({ source, dest, prepared, target, limits: tinyLimits(), signal: new AbortController().signal, now: () => NOW, ...options });
}

/** Médias du SSD, sans les fichiers de l'appli. */
export function media(ssd: FakeDirectoryHandle, folder = FOLDER): Record<string, string> {
  const dir = ssd.at(folder);
  const all = dir instanceof FakeDirectoryHandle ? dir.files() : {};
  return Object.fromEntries(Object.entries(all).filter(([name]) => !name.startsWith('LISEZ-MOI')));
}

export function file(root: FakeDirectoryHandle, path: string): FakeFileHandle {
  const node = root.at(path);
  if (!(node instanceof FakeFileHandle)) throw new Error(`fichier absent : ${path}`);
  return node;
}
