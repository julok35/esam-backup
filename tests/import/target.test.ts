import { describe, expect, it } from 'vitest';
import { destinationProblem, foldersOverlap, nearbyInterventions, resolveTarget, scanCard } from '../../src/import';
import { FsaDirectoryBackend, ReadOnlySource } from '../../src/storage';
import { FakeDirectoryHandle, type FakeTree } from '../helpers/fake-fs';

const dest = (tree: FakeTree) => new FsaDirectoryBackend(FakeDirectoryHandle.from('SSD', tree).asHandle());
const problem = (name: string, tree: FakeTree) => destinationProblem(new ReadOnlySource(FakeDirectoryHandle.from(name, tree).asHandle()));

describe('choix du SSD', () => {
  it('refuse une carte mémoire', async () => {
    expect(await problem('media', { DCIM: {} })).toMatch(/carte mémoire/);
    expect(await problem('DCIM', { DJI_001: {} })).toMatch(/carte mémoire/);
    expect(await problem('100MEDIA', {})).toMatch(/carte mémoire/);
  });

  it('refuse le dossier ESAM lui-même', async () => {
    expect(await problem('ESAM', {})).toMatch(/SSD lui-même/);
  });

  it('accepte un SSD vide, un SSD déjà utilisé, même avec un dossier DCIM', async () => {
    expect(await problem('5298-D0F1', {})).toBeNull();
    expect(await problem('5298-D0F1', { ESAM: {}, DCIM: {} })).toBeNull();
  });

  it('reconnaît deux dossiers identiques ou imbriqués', async () => {
    const ssd = FakeDirectoryHandle.from('SSD', { ESAM: {} });
    const inside = ssd.children.get('ESAM') as FakeDirectoryHandle;
    expect(await foldersOverlap(ssd.asHandle(), ssd.asHandle())).toBe(true);
    expect(await foldersOverlap(ssd.asHandle(), inside.asHandle())).toBe(true);
    expect(await foldersOverlap(inside.asHandle(), ssd.asHandle())).toBe(true);
    expect(await foldersOverlap(ssd.asHandle(), FakeDirectoryHandle.from('SSD', {}).asHandle())).toBe(false);
  });
});

describe('dossier de destination', () => {
  it('saisie vide : noms de repli numérotés', async () => {
    const ssd = dest({ ESAM: { '01 - Secours': { '2026': { '2026-10-18 Sauvegarde intervention 1 - à renommer': {} } } } });
    expect(await resolveTarget(ssd, { date: '2026-10-18', animals: '', place: '', source: '' })).toEqual({
      path: 'ESAM/01 - Secours/2026/2026-10-18 Sauvegarde intervention 2 - à renommer/Import1 - à renommer',
      intervention: '2026-10-18 Sauvegarde intervention 2 - à renommer',
      source: 'Import1 - à renommer',
    });
  });

  it('reprend un dossier existant qui ne diffère que par la casse', async () => {
    const ssd = dest({ ESAM: { '01 - Secours': { '2026': { '2026-10-18 Dolly - Mont Granier': { 'Drone M30T': {} } } } } });
    const target = await resolveTarget(ssd, { date: '2026-10-18', animals: 'dolly', place: 'mont granier', source: 'drone m30t' });
    expect(target.path).toBe('ESAM/01 - Secours/2026/2026-10-18 Dolly - Mont Granier/Drone M30T');
  });

  it("propose les dossiers récents, y compris de l'année précédente début janvier", async () => {
    const ssd = dest({ ESAM: { '01 - Secours': { '2026': { '2026-12-30 Rex - Belledonne': {}, '2026-12-01 Vieux - Lieu': {} }, '2027': { '2027-01-01 Max - Vercors': {} } } } });
    const found = await nearbyInterventions(ssd, '2027-01-02');
    expect(found.map((f) => `${f.year}/${f.name}`)).toEqual(['2027/2027-01-01 Max - Vercors', '2026/2026-12-30 Rex - Belledonne']);
    const [, old] = found;
    expect((await resolveTarget(ssd, { date: '2027-01-02', animals: '', place: '', source: 'Kévin', existing: old ?? null })).path).toBe('ESAM/01 - Secours/2026/2026-12-30 Rex - Belledonne/Kévin');
  });
});

describe('parcours de la carte', () => {
  it('écarte les fichiers techniques et garde tout le reste', async () => {
    const card = FakeDirectoryHandle.from('CARTE', { '.DS_Store': 'x', '._A.JPG': 'x', 'System Volume Information': { x: 'x' }, DCIM: { 'A.JPG': 'photo' }, 'LOST.DIR': { '123': 'z' } });
    const scan = await scanCard(new ReadOnlySource(card.asHandle()));
    expect(scan.files.map((f) => f.relativePath)).toEqual(['DCIM/A.JPG', 'LOST.DIR/123']);
    expect(scan).toMatchObject({ totalBytes: 6, unreadable: [] });
  });
});
