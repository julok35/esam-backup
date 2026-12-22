/* Choix d'un dossier (carte ou SSD). À appeler depuis un appui sur un bouton. */

export interface PickResult {
  handle: FileSystemDirectoryHandle;
  /** Option startIn effectivement acceptée ("removable", ou "aucune"). */
  startIn: string;
}

export function canPickDirectory(): boolean {
  return typeof window.showDirectoryPicker === 'function';
}

/**
 * Ouvre le sélecteur de dossier. Essaie d'abord startIn: 'removable' (option non
 * standard, refusée par TypeError si Chrome ne la connaît pas), puis sans startIn.
 */
export async function pickDirectory(mode: FileSystemPermissionMode, id: string): Promise<PickResult> {
  const picker = window.showDirectoryPicker;
  if (typeof picker !== 'function') throw new DOMException('showDirectoryPicker absent', 'NotSupportedError');
  try {
    const options = { mode, id, startIn: 'removable' } as unknown as DirectoryPickerOptions;
    return { handle: await picker.call(window, options), startIn: 'removable' };
  } catch (error) {
    if (!(error instanceof TypeError)) throw error;
  }
  return { handle: await picker.call(window, { mode, id }), startIn: 'aucune (removable refusé)' };
}
