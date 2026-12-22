/* Parcours complet de la carte, en lecture seule. */
import type { ImportCandidate } from '../core';
import { joinPath, type ReadableStorage } from '../storage';

export interface CardScan {
  files: ImportCandidate[];
  totalBytes: number;
  /** Chemins des dossiers et fichiers que le téléphone n'arrive pas à lire. */
  unreadable: string[];
}

/** Fichiers techniques posés par les ordinateurs, sans aucun média. Tout le reste est copié. */
const SYSTEM_DIRS = new Set(['system volume information', '$recycle.bin', '.trashes', '.spotlight-v100', '.fseventsd', '.temporaryitems']);
const SYSTEM_FILES = new Set(['.ds_store', 'thumbs.db', 'desktop.ini']);

function isSystemEntry(name: string, kind: 'file' | 'directory'): boolean {
  const lower = name.toLowerCase();
  return kind === 'directory' ? SYSTEM_DIRS.has(lower) : SYSTEM_FILES.has(lower) || lower.startsWith('._');
}

/**
 * Liste tous les fichiers de la carte, du plus ancien au plus récent. Un dossier
 * illisible est noté sans arrêter le parcours ; si la racine ne se lit pas, l'erreur
 * remonte (carte débranchée ou accès refusé).
 */
export async function scanCard(source: ReadableStorage, onProgress?: (files: number, bytes: number) => void): Promise<CardScan> {
  const files: ImportCandidate[] = [];
  const unreadable: string[] = [];
  let totalBytes = 0;
  const queue = [''];
  for (let dir = queue.shift(); dir !== undefined; dir = queue.shift()) {
    let entries;
    try {
      entries = await source.list(dir);
    } catch (error) {
      if (dir === '') throw error;
      unreadable.push(dir);
      continue;
    }
    for (const entry of entries) {
      if (isSystemEntry(entry.name, entry.kind)) continue;
      const path = joinPath(dir, entry.name);
      if (entry.kind === 'directory') queue.push(path);
      else if (entry.size === null || entry.lastModified === null) unreadable.push(path);
      else {
        files.push({ name: entry.name, size: entry.size, mtime: entry.lastModified, relativePath: path });
        totalBytes += entry.size;
      }
    }
    onProgress?.(files.length, totalBytes);
  }
  // Carte retirée pendant le parcours : tout paraîtrait illisible. L'erreur est plus claire.
  if (unreadable.length > 0) await source.list('');
  files.sort((a, b) => a.mtime - b.mtime || (a.relativePath < b.relativePath ? -1 : 1));
  return { files, totalBytes, unreadable };
}
