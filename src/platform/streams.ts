/* Lecture d'un flux morceau par morceau, et redécoupage en morceaux de taille fixe. */

/** Parcourt un flux morceau par morceau (sans dépendre de l'itération asynchrone native). */
export async function* streamChunks(stream: ReadableStream<Uint8Array>): AsyncGenerator<Uint8Array> {
  const reader = stream.getReader();
  try {
    for (;;) {
      const { done, value } = await reader.read();
      if (done) return;
      yield value;
    }
  } finally {
    reader.releaseLock();
  }
}

/**
 * Regroupe les morceaux d'un flux (dont la taille est choisie par le navigateur)
 * en morceaux de `size` octets, le dernier pouvant être plus court. Chaque morceau
 * produit est un tableau neuf. `onRead` reçoit la taille de chaque morceau natif
 * (pour connaître la taille réellement lue par le navigateur).
 */
export async function* rechunk(
  source: AsyncIterable<Uint8Array>,
  size: number,
  onRead?: (nativeChunkBytes: number) => void,
): AsyncGenerator<Uint8Array> {
  if (!Number.isInteger(size) || size <= 0) throw new RangeError(`morceau invalide : ${size}`);
  let buffer = new Uint8Array(size);
  let filled = 0;
  for await (const piece of source) {
    onRead?.(piece.byteLength);
    let offset = 0;
    while (offset < piece.byteLength) {
      const take = Math.min(size - filled, piece.byteLength - offset);
      buffer.set(piece.subarray(offset, offset + take), filled);
      filled += take;
      offset += take;
      if (filled === size) {
        yield buffer;
        buffer = new Uint8Array(size);
        filled = 0;
      }
    }
  }
  if (filled > 0) yield buffer.slice(0, filled);
}
