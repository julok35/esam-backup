/*
 * Garde-fous au choix des dossiers. Se tromper de support (désigner la carte comme
 * SSD) ferait écrire sur la carte : on refuse avant la moindre écriture.
 */
import { RESCUE_FOLDER, ROOT_FOLDER, SYSTEM_FOLDER } from '../core';
import type { ReadableStorage } from '../storage';

/** Dossiers d'appareil photo (norme DCF : « 100MEDIA », « 101_0001 ») et de drone (« DJI_001 »). */
const CAMERA_FOLDER = /^(dcim|\d{3}[a-z0-9_]{5}|dji_\d.*)$/i;

/** Message si ce dossier ne peut pas servir de destination, null s'il convient. Ne fait que lire. */
export async function destinationProblem(folder: ReadableStorage): Promise<string | null> {
  const names = (await folder.list('')).filter((e) => e.kind === 'directory').map((e) => e.name);
  const has = (name: string): boolean => names.some((n) => n.toLowerCase() === name.toLowerCase());
  if (folder.label.toLowerCase() === ROOT_FOLDER.toLowerCase() || (has(RESCUE_FOLDER) && has(SYSTEM_FOLDER))) {
    return `Choisissez le SSD lui-même, pas le dossier « ${folder.label} » qu'il contient.`;
  }
  if (has(ROOT_FOLDER)) return null;
  if (CAMERA_FOLDER.test(folder.label) || names.some((n) => CAMERA_FOLDER.test(n))) {
    return `« ${folder.label} » ressemble à une carte mémoire : rien n'y sera écrit. Choisissez le SSD. Si c'est bien le SSD, créez-y d'abord un dossier « ${ROOT_FOLDER} » avec l'appli Fichiers du téléphone, puis recommencez.`;
  }
  return null;
}

/** Vrai si les deux dossiers sont le même, ou si l'un contient l'autre. */
export async function foldersOverlap(a: FileSystemDirectoryHandle, b: FileSystemDirectoryHandle): Promise<boolean> {
  if (await a.isSameEntry(b)) return true;
  const inside = async (outer: FileSystemDirectoryHandle, inner: FileSystemDirectoryHandle): Promise<boolean> => {
    try {
      return (await outer.resolve(inner)) !== null;
    } catch {
      return false; // resolve() indisponible : isSameEntry a déjà écarté le cas courant
    }
  };
  return (await inside(a, b)) || (await inside(b, a));
}
