/* Dossier de destination : intervention existante ou nouvelle, puis sous-dossier source. */
import {
  fallbackInterventionName,
  findNearbyInterventions,
  interventionPath,
  nameKey,
  nextFallbackNumber,
  nextImportNumber,
  normalizeInterventionName,
  parseInterventionName,
  RESCUE_FOLDER,
  ROOT_FOLDER,
  sourceFolderName,
  yearFolder,
  type NearbyIntervention,
} from '../core';
import { joinPath, type ReadableStorage } from '../storage';
import { listOrEmpty } from './index-store';

export interface ExistingIntervention extends NearbyIntervention {
  year: string;
}

export interface TargetInput {
  /** AAAA-MM-JJ. */
  date: string;
  animals: string;
  place: string;
  source: string;
  /** Dossier existant auquel se rattacher : date, animal et lieu sont alors ignorés. */
  existing?: { name: string; year: string } | null;
}

export interface ImportTarget {
  /** Chemin complet depuis la racine du SSD. */
  path: string;
  intervention: string;
  source: string;
}

async function folderNames(dest: ReadableStorage, path: string): Promise<string[]> {
  return (await listOrEmpty(dest, path)).filter((e) => e.kind === 'directory').map((e) => e.name);
}

/** Dossiers de la même date ou des trois jours précédents (y compris de part et d'autre du 1er janvier). */
export async function nearbyInterventions(dest: ReadableStorage, date: string): Promise<ExistingIntervention[]> {
  const year = yearFolder(date);
  const found: ExistingIntervention[] = [];
  for (const y of [year, String(Number(year) - 1).padStart(4, '0')]) {
    if (y !== year && !/-01-0[1-3]$/.test(date)) continue;
    const names = await folderNames(dest, joinPath(ROOT_FOLDER, RESCUE_FOLDER, y));
    found.push(...findNearbyInterventions(names, date).map((n) => ({ ...n, year: y })));
  }
  return found;
}

/**
 * Noms définitifs. Un dossier existant est repris tel quel s'il ne diffère que par la
 * casse (exFAT ne les distingue pas). Ne crée rien.
 */
export async function resolveTarget(dest: ReadableStorage, input: TargetInput): Promise<ImportTarget> {
  let year: string;
  let intervention: string;
  if (input.existing) {
    ({ year, name: intervention } = input.existing);
  } else {
    year = yearFolder(input.date);
    const names = await folderNames(dest, joinPath(ROOT_FOLDER, RESCUE_FOLDER, year));
    const wanted = normalizeInterventionName(input) ?? fallbackInterventionName(input.date, nextFallbackNumber(names, input.date));
    intervention = names.find((n) => nameKey(n) === nameKey(wanted)) ?? wanted;
  }
  const sources = await folderNames(dest, joinPath(...interventionPath({ year, intervention })));
  const wanted = sourceFolderName(input.source, nextImportNumber(sources));
  const source = sources.find((n) => nameKey(n) === nameKey(wanted)) ?? wanted;
  return { path: joinPath(...interventionPath({ year, intervention, source })), intervention, source };
}

/** « Dolly et Max - Mont Granier » pour un bouton : le nom sans sa date. */
export function shortInterventionName(name: string): string {
  const parsed = parseInterventionName(name);
  if (!parsed) return name;
  return parsed.place === '' ? parsed.animals : `${parsed.animals} - ${parsed.place}`;
}
