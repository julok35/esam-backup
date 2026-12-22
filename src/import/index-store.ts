/*
 * Lecture et écriture de l'index des empreintes sur le SSD (ESAM/_systeme/).
 *
 * Deux exemplaires : sur Android, Chrome recopie le fichier au moment de la
 * fermeture, une coupure à cet instant peut l'abîmer. L'autre reste alors lisible.
 */
import { CoreError, createIndex, INDEX_FILE_NAME, parseIndex, ROOT_FOLDER, serializeIndex, storedPaths, systemPath, type MediaIndex } from '../core';
import { joinPath, StorageError, type ReadableStorage, type StorageBackend, type StorageEntry } from '../storage';

const INDEX_PATH = joinPath(...systemPath(INDEX_FILE_NAME));
const COPY_PATH = joinPath(...systemPath(INDEX_FILE_NAME.replace('.json', '.copie.json')));

export async function readText(storage: ReadableStorage, path: string): Promise<string | null> {
  try {
    const { stream } = await storage.openRead(path);
    return await new Response(stream as ReadableStream<Uint8Array<ArrayBuffer>>).text();
  } catch (error) {
    if (error instanceof StorageError && error.code === 'not-found') return null;
    throw error;
  }
}

/** Écrit un petit fichier de l'appli (index, journal), en remplaçant l'ancien. */
export async function writeText(dest: StorageBackend, path: string, text: string): Promise<void> {
  const writer = await dest.openWriter(path, { ifExists: 'replace' });
  try {
    await writer.write(new TextEncoder().encode(text));
    await writer.close();
  } catch (error) {
    await writer.abort();
    throw error;
  }
}

/** « 2026-10-18 14-03-21 » : heure locale, sans caractère interdit sur exFAT. */
export function fileStamp(at: Date): string {
  const pad = (n: number): string => String(n).padStart(2, '0');
  return `${at.getFullYear()}-${pad(at.getMonth() + 1)}-${pad(at.getDate())} ${pad(at.getHours())}-${pad(at.getMinutes())}-${pad(at.getSeconds())}`;
}

export interface LoadedIndex {
  index: MediaIndex;
  /** Message à afficher si l'index était abîmé et n'a pas pu être récupéré. */
  warning: string | null;
}

/**
 * Charge l'index : premier exemplaire lisible. Les deux abîmés : on repart d'un index
 * vide (les fichiers seront recopiés, jamais perdus) après avoir gardé le texte abîmé.
 * Une erreur d'accès au SSD remonte : elle ne doit pas passer pour un index vide.
 */
export async function loadIndex(dest: StorageBackend, now: Date): Promise<LoadedIndex> {
  let damaged: string | null = null;
  for (const path of [INDEX_PATH, COPY_PATH]) {
    const text = await readText(dest, path);
    if (text === null) continue;
    try {
      return { index: parseIndex(text), warning: null };
    } catch (error) {
      if (!(error instanceof CoreError)) throw error;
      damaged ??= text;
    }
  }
  if (damaged === null) return { index: createIndex(), warning: null };
  await writeText(dest, joinPath(...systemPath(`index-empreintes abîmé ${fileStamp(now)}.json`)), damaged);
  return {
    index: createIndex(),
    warning: 'La liste des fichiers déjà sauvegardés était abîmée : les fichiers de cette carte seront tous copiés, même ceux déjà présents sur le SSD. Rien n\'est perdu.',
  };
}

export async function saveIndex(dest: StorageBackend, index: MediaIndex): Promise<void> {
  const text = serializeIndex(index);
  await writeText(dest, INDEX_PATH, text);
  await writeText(dest, COPY_PATH, text);
}

/**
 * Retire de l'index les entrées dont le fichier n'est plus sur le SSD (ou n'a plus la
 * bonne taille). Sans ce contrôle, un fichier effacé du SSD serait annoncé « déjà
 * sauvegardé » et la carte pourrait être formatée à tort. Seules les entrées dont la
 * taille existe sur la carte sont contrôlées : les autres ne peuvent pas correspondre.
 */
export async function dropMissingEntries(dest: ReadableStorage, index: MediaIndex, cardSizes: ReadonlySet<number>): Promise<MediaIndex> {
  const folders = new Map<string, Map<string, number | null>>();
  const sizeOnSsd = async (path: string): Promise<number | null> => {
    const cut = path.lastIndexOf('/');
    const folder = path.slice(0, cut);
    let listing = folders.get(folder);
    if (!listing) {
      listing = new Map((await listOrEmpty(dest, joinPath(ROOT_FOLDER, folder))).map((e) => [e.name, e.size]));
      folders.set(folder, listing);
    }
    return listing.get(path.slice(cut + 1)) ?? null;
  };
  const entries = [];
  for (const entry of index.entries) {
    if (cardSizes.has(entry.size)) {
      let found: number | null = 0;
      for (const path of storedPaths(entry)) {
        const size = await sizeOnSsd(path);
        found = found === null || size === null ? null : found + size;
      }
      if (found !== entry.size) continue;
    }
    entries.push(entry);
  }
  return { version: index.version, entries };
}

/** Contenu d'un dossier, vide s'il n'existe pas. Toute autre erreur remonte. */
export async function listOrEmpty(storage: ReadableStorage, path: string): Promise<StorageEntry[]> {
  try {
    return await storage.list(path);
  } catch (error) {
    if (error instanceof StorageError && error.code === 'not-found') return [];
    throw error;
  }
}
