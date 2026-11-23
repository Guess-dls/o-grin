import { createContext, createElement, useContext, type ReactNode } from "react";

const DB_NAME = "ogrin-private-offline";
const DB_VERSION = 1;
const SNAPSHOTS = "snapshots";
const MEDIA = "media";
export const MAX_OFFLINE_MEDIA_BYTES = 50 * 1024 * 1024;

type SnapshotRecord<T> = {
  key: string;
  userId: string;
  value: T;
  updatedAt: number;
};

type MediaRecord = {
  key: string;
  userId: string;
  blob: Blob;
  updatedAt: number;
};

let database: Promise<IDBDatabase> | null = null;

export function offlineSnapshotKey(userId: string, kind: string, itemId = "main") {
  return `${userId}:${kind}:${itemId}`;
}

export function offlineMediaKey(userId: string, bucket: string, path: string) {
  return `${userId}:${bucket}:${path}`;
}

function openDatabase() {
  if (database) return database;
  database = new Promise<IDBDatabase>((resolve, reject) => {
    if (typeof indexedDB === "undefined") {
      reject(new Error("Stockage hors connexion indisponible"));
      return;
    }
    const request = indexedDB.open(DB_NAME, DB_VERSION);
    request.onupgradeneeded = () => {
      const db = request.result;
      for (const name of [SNAPSHOTS, MEDIA]) {
        const store = db.objectStoreNames.contains(name)
          ? request.transaction!.objectStore(name)
          : db.createObjectStore(name, { keyPath: "key" });
        if (!store.indexNames.contains("userId")) store.createIndex("userId", "userId");
      }
    };
    request.onsuccess = () => resolve(request.result);
    request.onerror = () => reject(request.error ?? new Error("Ouverture du stockage impossible"));
    request.onblocked = () => reject(new Error("Stockage hors connexion bloqué"));
  });
  return database;
}

function result<T>(request: IDBRequest<T>) {
  return new Promise<T>((resolve, reject) => {
    request.onsuccess = () => resolve(request.result);
    request.onerror = () => reject(request.error ?? new Error("Lecture du stockage impossible"));
  });
}

function completed(transaction: IDBTransaction) {
  return new Promise<void>((resolve, reject) => {
    transaction.oncomplete = () => resolve();
    transaction.onerror = () => reject(transaction.error ?? new Error("Écriture du stockage impossible"));
    transaction.onabort = () => reject(transaction.error ?? new Error("Écriture du stockage annulée"));
  });
}

export async function readOfflineSnapshot<T>(userId: string, kind: string, itemId = "main"): Promise<T | null> {
  const db = await openDatabase();
  const record = await result(
    db.transaction(SNAPSHOTS, "readonly").objectStore(SNAPSHOTS).get(offlineSnapshotKey(userId, kind, itemId)),
  ) as SnapshotRecord<T> | undefined;
  return record?.value ?? null;
}

export async function writeOfflineSnapshot<T>(userId: string, kind: string, value: T, itemId = "main") {
  const db = await openDatabase();
  const transaction = db.transaction(SNAPSHOTS, "readwrite");
  transaction.objectStore(SNAPSHOTS).put({
    key: offlineSnapshotKey(userId, kind, itemId),
    userId,
    value,
    updatedAt: Date.now(),
  } satisfies SnapshotRecord<T>);
  await completed(transaction);
}

export async function readOfflineMedia(userId: string, bucket: string, path: string): Promise<Blob | null> {
  const db = await openDatabase();
  const record = await result(
    db.transaction(MEDIA, "readonly").objectStore(MEDIA).get(offlineMediaKey(userId, bucket, path)),
  ) as MediaRecord | undefined;
  return record?.blob ?? null;
}

export async function writeOfflineMedia(userId: string, bucket: string, path: string, blob: Blob) {
  if (!blob.size || blob.size > MAX_OFFLINE_MEDIA_BYTES) return;
  const db = await openDatabase();
  const transaction = db.transaction(MEDIA, "readwrite");
  transaction.objectStore(MEDIA).put({
    key: offlineMediaKey(userId, bucket, path),
    userId,
    blob,
    updatedAt: Date.now(),
  } satisfies MediaRecord);
  await completed(transaction);
}

export async function clearOfflineUser(userId: string) {
  if (!userId) return;
  const db = await openDatabase();
  const transaction = db.transaction([SNAPSHOTS, MEDIA], "readwrite");
  for (const name of [SNAPSHOTS, MEDIA]) {
    const store = transaction.objectStore(name);
    const keys = await result(store.index("userId").getAllKeys(userId));
    keys.forEach((key) => store.delete(key));
  }
  await completed(transaction);
}

type OfflineMessage = {
  status?: "pending" | "failed" | undefined;
  expires_at?: string | null | undefined;
  file?: File | undefined;
  uploaded?: boolean | undefined;
  localUrl?: string | undefined;
};

/** Only confirmed, currently visible messages become durable offline copies. */
export function cacheableMessages<T extends OfflineMessage>(messages: T[], now = Date.now()): T[] {
  return messages
    .filter((message) => !message.status && (!message.expires_at || new Date(message.expires_at).getTime() > now))
    .map((message) => {
      const copy = { ...message };
      delete copy.file;
      delete copy.uploaded;
      delete copy.localUrl;
      return copy;
    });
}

export function mergeQueuedMessages<T extends { client_id: string }>(confirmed: T[], queued: T[]): T[] {
  return [...confirmed, ...queued.filter((message) => !confirmed.some((x) => x.client_id === message.client_id))];
}

export function pendingTextMessages<T extends { status?: "pending" | "failed" | undefined; attachment_path: string | null }>(messages: T[]): T[] {
  return messages.filter((message) => message.status && !message.attachment_path);
}

export function activeGrinGroups<T extends { grins: { expires_at: string }[] }>(groups: T[], now = Date.now()): T[] {
  return groups
    .map((group) => ({ ...group, grins: group.grins.filter((grin) => new Date(grin.expires_at).getTime() > now) }))
    .filter((group) => group.grins.length > 0);
}

const OfflineUserContext = createContext<string | null>(null);

export function OfflineUserProvider({ userId, children }: { userId: string; children: ReactNode }) {
  return createElement(OfflineUserContext.Provider, { value: userId }, children);
}

export function useOfflineUserId() {
  return useContext(OfflineUserContext);
}
