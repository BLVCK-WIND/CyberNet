import { useSyncExternalStore } from 'react';
import type { CreateOrderRequest } from '@/types/order';

interface CheckoutAttempt {
  key: string;
  request: CreateOrderRequest;
  rejected?: boolean;
}

const checkoutChanged = 'customer:checkout-change';
const storageKey = (accountId: number) => `customer:checkout:${accountId}`;

function readSavedCheckout(accountId: number | undefined) {
  if (accountId == null) return null;
  try {
    return window.sessionStorage.getItem(storageKey(accountId));
  } catch {
    return null;
  }
}

function parseCheckout(saved: string | null): CheckoutAttempt | null {
  if (!saved) return null;
  try {
    const attempt = JSON.parse(saved) as CheckoutAttempt | null;
    return typeof attempt?.key === 'string' && Array.isArray(attempt.request?.items) ? attempt : null;
  } catch {
    return null;
  }
}

function subscribe(listener: () => void) {
  window.addEventListener(checkoutChanged, listener);
  return () => window.removeEventListener(checkoutChanged, listener);
}

export function usePendingCheckout(accountId: number | undefined) {
  const saved = useSyncExternalStore(subscribe, () => readSavedCheckout(accountId), () => null);
  return parseCheckout(saved);
}

export function getPendingCheckout(accountId: number) {
  return parseCheckout(readSavedCheckout(accountId));
}

function createCheckoutKey() {
  // getRandomValues also works when customers connect over HTTP on the local network.
  const bytes = crypto.getRandomValues(new Uint8Array(16));
  bytes[6] = (bytes[6] & 0x0f) | 0x40;
  bytes[8] = (bytes[8] & 0x3f) | 0x80;
  const hex = Array.from(bytes, (value) => value.toString(16).padStart(2, '0')).join('');
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`;
}

function saveCheckout(accountId: number, attempt: CheckoutAttempt) {
  window.sessionStorage.setItem(storageKey(accountId), JSON.stringify(attempt));
  window.dispatchEvent(new Event(checkoutChanged));
}

export function beginCheckout(accountId: number, request: CreateOrderRequest): CheckoutAttempt {
  const saved = getPendingCheckout(accountId);
  if (saved && !saved.rejected) return saved;

  const attempt = { key: saved?.key ?? createCheckoutKey(), request: saved?.request ?? request };
  try {
    // Each send can lose its response, even after an earlier rejection.
    saveCheckout(accountId, attempt);
  } catch {
    throw new Error('Không thể lưu lượt đặt. Vui lòng cho phép trình duyệt lưu dữ liệu rồi thử lại.');
  }
  return attempt;
}

// 401 reaches checkout only after the interceptor's refresh failed, so the server never handled the order.
// 408 and 429 ask the client to send again later.
const retryableClientStatuses = new Set([401, 408, 429]);

/**
 * A 4xx means the server refused this request, so the customer must edit it.
 * 5xx, network loss (status 0) and the statuses above keep the attempt for a retry with the same key.
 */
export function isRejectedCheckoutStatus(status: unknown): boolean {
  return typeof status === 'number' && status >= 400 && status < 500 && !retryableClientStatuses.has(status);
}

export function rejectCheckout(accountId: number, key: string) {
  const attempt = getPendingCheckout(accountId);
  if (attempt?.key !== key || attempt.rejected) return;
  try {
    saveCheckout(accountId, { ...attempt, rejected: true });
  } catch {
    // The saved request remains available for a retry if its status cannot be updated.
  }
}

export function finishCheckout(accountId: number, key: string) {
  if (getPendingCheckout(accountId)?.key !== key) return;
  try {
    window.sessionStorage.removeItem(storageKey(accountId));
  } catch {
    // If the entry is still available later, replaying it will return the same order.
  }
  window.dispatchEvent(new Event(checkoutChanged));
}
