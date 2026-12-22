import { describe, expect, it } from 'vitest';
import { parseIndex } from '../../src/core';
import { prepareImport } from '../../src/import';
import { FsaDirectoryBackend, ReadOnlySource } from '../../src/storage';
import type { FakeDirectoryHandle } from '../helpers/fake-fs';
import { backup, file, FOLDER, makeCard, makeSsd, media, NOW, tinyLimits } from './helpers';

const INDEX = 'ESAM/_systeme/index-empreintes.json';
const readIndex = (ssd: FakeDirectoryHandle) => parseIndex(ssd.files()[INDEX] ?? '');

async function plan(card: FakeDirectoryHandle, ssd: FakeDirectoryHandle) {
  return (await prepareImport(new ReadOnlySource(card.asHandle()), new FsaDirectoryBackend(ssd.asHandle()), NOW)).plan;
}

describe('sauvegarde complète', () => {
  it('copie, vérifie, indexe, et ne modifie jamais la carte', async () => {
    const card = makeCard({ DCIM: { DJI_001: { 'A.MP4': 'video', 'A.SRT': 'srt' } }, 'VIDE.TXT': '' });
    const ssd = makeSsd();
    const report = await backup(card, ssd);
    expect(report).toMatchObject({ status: 'complete', copiedCount: 3, copiedBytes: 8, failed: [], alreadySavedCount: 0, warnings: [] });
    expect(media(ssd)).toEqual({ 'A.MP4': 'video', 'A.SRT': 'srt', 'VIDE.TXT': '' });
    expect(readIndex(ssd).entries).toHaveLength(3);
    expect(Object.keys(ssd.files()).filter((p) => p.includes('journaux'))).toEqual(['ESAM/_systeme/journaux/2026-10-18 15-00-00 Drone M30T.json']);
    expect(card.log.mutations).toEqual([]);
  });

  it('ne recopie rien au second passage', async () => {
    const card = makeCard({ 'A.MP4': 'video' });
    const ssd = makeSsd();
    await backup(card, ssd);
    expect((await plan(card, ssd)).nothingNew).toBe(true);
  });

  it("recopie un fichier effacé du SSD au lieu de l'annoncer déjà sauvegardé", async () => {
    const card = makeCard({ 'A.MP4': 'video', 'B.MP4': 'autre!' });
    const ssd = makeSsd();
    await backup(card, ssd);
    await (ssd.at(FOLDER) as FakeDirectoryHandle).removeEntry('A.MP4');
    expect((await plan(card, ssd)).summary.copy.count).toBe(1);
    const report = await backup(card, ssd);
    expect(report).toMatchObject({ status: 'complete', copiedCount: 1, alreadySavedCount: 1 });
    expect(media(ssd)).toEqual({ 'A.MP4': 'video', 'B.MP4': 'autre!' });
  });

  it('même nom, contenu différent : suffixe ; même contenu, autre nom : pas de copie', async () => {
    const card = makeCard({ D1: { 'A.MP4': 'un' }, D2: { 'A.MP4': 'deux!' }, D3: { 'a.mp4': 'tr' }, D4: { 'COPIE.MP4': 'un' } });
    const ssd = makeSsd();
    const report = await backup(card, ssd);
    expect(report).toMatchObject({ status: 'complete', copiedCount: 3, alreadySavedCount: 1 });
    expect(media(ssd)).toEqual({ 'A.MP4': 'un', 'A_2.MP4': 'deux!', 'a_3.mp4': 'tr' });
  });

  it("n'écrase jamais un fichier inconnu déjà présent, et adopte une copie conforme oubliée par l'index", async () => {
    const card = makeCard({ 'A.MP4': 'video', 'B.MP4': 'neuf!' });
    const ssd = makeSsd({ ESAM: { '01 - Secours': { '2026': { '2026-10-18 Dolly - Mont Granier': { 'Drone M30T': { 'A.MP4': 'video', 'B.MP4': 'vieux' } } } } } });
    const report = await backup(card, ssd);
    expect(report).toMatchObject({ status: 'complete', copiedCount: 1, alreadySavedCount: 1 });
    expect(media(ssd)).toEqual({ 'A.MP4': 'video', 'B.MP4': 'vieux', 'B_2.MP4': 'neuf!' });
    expect(readIndex(ssd).entries).toHaveLength(2);
  });

  it("remplit le fichier vide laissé par une copie coupée net", async () => {
    const card = makeCard({ 'A.MP4': 'video' });
    const ssd = makeSsd({ ESAM: { '01 - Secours': { '2026': { '2026-10-18 Dolly - Mont Granier': { 'Drone M30T': { 'A.MP4': '' } } } } } });
    await backup(card, ssd);
    expect(media(ssd)).toEqual({ 'A.MP4': 'video' });
  });
});

describe('fichiers trop gros pour le téléphone', () => {
  const BIG = '0123456789abcdefghijklmnopqrstuvwxyz';

  it.each(['write', 'close'] as const)('échec à %s : enregistre en morceaux vérifiés, sans reste', async (failOn) => {
    const card = makeCard({ 'BIG.MP4': BIG, 'BIG2.MP4': `${BIG}!`, 'P.JPG': 'photo' });
    const ssd = makeSsd();
    Object.assign(ssd.log, { failOn });
    const limits = tinyLimits();
    // L'index et le journal dépassent quelques octets : la limite ne vise que les médias.
    ssd.log.onWrite = (name) => (ssd.log.maxFileBytes = /\.json$|LISEZ/.test(name) ? Infinity : 8);
    const report = await backup(card, ssd, { limits });
    expect(report).toMatchObject({ status: 'complete', copiedCount: 3, splitCount: 2, warnings: [] });
    const saved = media(ssd);
    const parts = Object.keys(saved).filter((n) => n.startsWith('BIG.MP4')).sort();
    expect(parts).toEqual(['BIG.MP4.001', 'BIG.MP4.002', 'BIG.MP4.003', 'BIG.MP4.004', 'BIG.MP4.005']);
    expect(parts.map((n) => saved[n]).join('')).toBe(BIG);
    expect(saved['P.JPG']).toBe('photo');
    expect(limits).toMatchObject({ partSize: 8, confirmed: true });
    expect(ssd.at(`${FOLDER}/LISEZ-MOI fichiers en morceaux.txt`)).toBeDefined();
    // Reconnu au passage suivant, et recopié si un seul morceau manque.
    expect((await plan(card, ssd)).nothingNew).toBe(true);
    await (ssd.at(FOLDER) as FakeDirectoryHandle).removeEntry('BIG.MP4.003');
    expect((await plan(card, ssd)).summary.copy.count).toBe(1);
  });

  it('un échec passager ne provoque pas de découpage', async () => {
    const card = makeCard({ 'BIG.MP4': BIG });
    const ssd = makeSsd();
    let failures = 1;
    ssd.log.onWrite = () => {
      if (failures-- > 0) throw new DOMException('', 'NoModificationAllowedError');
    };
    expect(await backup(card, ssd)).toMatchObject({ status: 'complete', splitCount: 0 });
    expect(media(ssd)).toEqual({ 'BIG.MP4': BIG });
  });

  it('abandonne proprement si même les plus petits morceaux échouent, et continue', async () => {
    const card = makeCard({ 'BIG.MP4': BIG, 'P.JPG': 'p' });
    const ssd = makeSsd();
    ssd.log.onWrite = (name) => {
      if (name.startsWith('BIG')) throw new DOMException('', 'NoModificationAllowedError');
    };
    const report = await backup(card, ssd);
    expect(report).toMatchObject({ status: 'incomplete', copiedCount: 1, failed: [{ path: 'BIG.MP4' }] });
    expect(media(ssd)).toEqual({ 'P.JPG': 'p' });
  });
});

describe('incidents', () => {
  it('copie abîmée : refaite', async () => {
    const card = makeCard({ 'A.MP4': 'video' });
    const ssd = makeSsd();
    ssd.log.corruptOnce = 'A.MP4';
    expect((await backup(card, ssd)).status).toBe('complete');
    expect(media(ssd)).toEqual({ 'A.MP4': 'video' });
  });

  it("copie toujours abîmée : effacée et signalée, jamais annoncée sauvegardée", async () => {
    const card = makeCard({ 'A.MP4': 'video' });
    const ssd = makeSsd();
    ssd.log.onWrite = (name) => {
      if (name === 'A.MP4') ssd.log.corruptOnce = name;
    };
    const report = await backup(card, ssd);
    expect(report).toMatchObject({ status: 'incomplete', copiedCount: 0, failed: [{ path: 'A.MP4' }] });
    expect(media(ssd)).toEqual({});
    expect(readIndex(ssd).entries).toEqual([]);
  });

  it('SSD débranché en cours de route : arrêt clair, puis reprise', async () => {
    const card = makeCard({ 'A.MP4': 'video', 'B.MP4': 'suite!', 'C.MP4': 'fin' });
    const ssd = makeSsd();
    ssd.log.onWrite = (name) => {
      if (name === 'B.MP4') ssd.log.unplugged = true;
    };
    const report = await backup(card, ssd);
    expect(report).toMatchObject({ status: 'incomplete', copiedCount: 1, failed: [], notProcessedCount: 2 });
    expect(report.stopReason).toMatch(/SSD ne répond plus/);
    delete ssd.log.onWrite;
    ssd.log.unplugged = false;
    expect((await backup(card, ssd)).status).toBe('complete');
    expect(media(ssd)).toEqual({ 'A.MP4': 'video', 'B.MP4': 'suite!', 'C.MP4': 'fin' });
  });

  it('carte débranchée en cours de route : arrêt clair, rien de partiel', async () => {
    const card = makeCard({ 'A.MP4': 'video', 'B.MP4': 'suite!' });
    const ssd = makeSsd();
    ssd.log.onWrite = () => (card.log.unplugged = true);
    const report = await backup(card, ssd);
    expect(report).toMatchObject({ status: 'incomplete', copiedCount: 1, notProcessedCount: 1 });
    expect(report.stopReason).toMatch(/carte ne répond plus/);
    expect(media(ssd)).toEqual({ 'A.MP4': 'video' });
  });

  it('SSD plein : arrêt clair, rien de partiel', async () => {
    const card = makeCard({ 'A.MP4': 'video', 'B.MP4': '0123456789abcdefghijklmnopqrstuvwxyz' });
    const ssd = makeSsd();
    ssd.log.onWrite = (name) => (ssd.log.capacity = /\.json$/.test(name) ? Infinity : 20);
    const report = await backup(card, ssd);
    expect(report).toMatchObject({ status: 'incomplete', copiedCount: 1, notProcessedCount: 1 });
    expect(report.stopReason).toMatch(/Plus assez de place/);
    expect(media(ssd)).toEqual({ 'A.MP4': 'video' });
  });

  it('fichier illisible sur la carte : les autres sont copiés, le résultat reste incomplet', async () => {
    const card = makeCard({ DCIM: { 'A.MP4': 'video', 'B.MP4': 'suite!' } });
    file(card, 'DCIM/A.MP4').unreadable = true;
    const ssd = makeSsd();
    const report = await backup(card, ssd);
    expect(report).toMatchObject({ status: 'incomplete', copiedCount: 1, unreadable: ['DCIM/A.MP4'] });
    expect(media(ssd)).toEqual({ 'B.MP4': 'suite!' });
  });

  it("arrêt demandé : le fichier en cours est effacé, les précédents gardés et indexés", async () => {
    const card = makeCard({ 'A.MP4': 'video', 'B.MP4': 'suite!' });
    const ssd = makeSsd();
    const controller = new AbortController();
    ssd.log.onWrite = (name) => {
      if (name === 'B.MP4') controller.abort();
    };
    const report = await backup(card, ssd, { signal: controller.signal });
    expect(report).toMatchObject({ status: 'cancelled', copiedCount: 1, notProcessedCount: 1 });
    expect(media(ssd)).toEqual({ 'A.MP4': 'video' });
    expect(readIndex(ssd).entries).toHaveLength(1);
  });

  it("index non enregistré : médias en sécurité, mais l'utilisateur est prévenu", async () => {
    const card = makeCard({ 'A.MP4': 'video' });
    const ssd = makeSsd();
    ssd.log.onWrite = (name) => {
      if (name.endsWith('.json')) throw new DOMException('', 'NoModificationAllowedError');
    };
    const report = await backup(card, ssd);
    expect(report.status).toBe('complete');
    expect(report.warnings).toHaveLength(2);
  });
});

describe('index abîmé', () => {
  it("se rabat sur la copie de l'index", async () => {
    const card = makeCard({ 'A.MP4': 'video' });
    const ssd = makeSsd();
    await backup(card, ssd);
    file(ssd, INDEX).data = new TextEncoder().encode('{"version": 1, "entr');
    expect((await plan(card, ssd)).nothingNew).toBe(true);
  });

  it('les deux exemplaires abîmés : prévient, garde une trace, ne perd rien', async () => {
    const card = makeCard({ 'A.MP4': 'video' });
    const ssd = makeSsd();
    await backup(card, ssd);
    for (const path of [INDEX, 'ESAM/_systeme/index-empreintes.copie.json']) file(ssd, path).data = new TextEncoder().encode('{');
    const prepared = await prepareImport(new ReadOnlySource(card.asHandle()), new FsaDirectoryBackend(ssd.asHandle()), NOW);
    expect(prepared.warning).toMatch(/abîmée/);
    expect(prepared.plan.nothingNew).toBe(false);
    expect(ssd.at('ESAM/_systeme/index-empreintes abîmé 2026-10-18 15-00-00.json')).toBeDefined();
  });

  it("SSD muet : l'erreur remonte au lieu de passer pour un index vide", async () => {
    const ssd = makeSsd({ ESAM: { _systeme: { 'index-empreintes.json': '{"version": 1, "entries": []}' } } });
    file(ssd, INDEX).unreadable = true;
    await expect(plan(makeCard({ 'A.MP4': 'video' }), ssd)).rejects.toThrow();
  });
});
