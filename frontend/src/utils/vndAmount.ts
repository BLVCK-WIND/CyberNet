// VND has no minor unit: the server rejects 10000.50 for every payment method.
export const WHOLE_VND_MESSAGE = 'Số tiền phải là số nguyên VNĐ, không có phần lẻ.';
export const VND_FORMAT_MESSAGE = 'Số tiền không hợp lệ: chỉ nhập số nguyên VNĐ không âm, ví dụ 10000 hoặc 10.000.';
const MINUTES_FORMAT_MESSAGE = 'Số phút không hợp lệ: chỉ nhập số nguyên không âm, ví dụ 60.';

export function isWholeVnd(amount: number) {
  return Number.isSafeInteger(amount);
}

export type TypedNumber = { kind: 'empty' } | { kind: 'invalid' } | { kind: 'number'; value: number };

/**
 * What an amount field reports to its form: a number, null when it is empty,
 * or NaN when its text is not a valid number. NaN keeps "wrong" apart from "empty".
 */
export type FieldNumber = number | null;

const PLAIN = /^\d+$/;
// Thousands groups of exactly three digits, all with the same separator: 10.000, 1,000,000.
const GROUPED_WITH_DOT = /^\d{1,3}(\.\d{3})+$/;
const GROUPED_WITH_COMMA = /^\d{1,3}(,\d{3})+$/;
// \s also matches the no-break space vi-VN Intl puts before ₫.
const CURRENCY_SUFFIX = /\s*(đ|₫|vnđ|vnd)$/i;

/** Reads text a person typed or pasted. Values from the server go through vndFromServer instead. */
export function parseWholeNumber(text: string): TypedNumber {
  const trimmed = text.trim();
  if (trimmed === '') return { kind: 'empty' };
  let digits: string;
  if (PLAIN.test(trimmed)) digits = trimmed;
  else if (GROUPED_WITH_DOT.test(trimmed)) digits = trimmed.replaceAll('.', '');
  else if (GROUPED_WITH_COMMA.test(trimmed)) digits = trimmed.replaceAll(',', '');
  else return { kind: 'invalid' };
  const value = Number(digits);
  return Number.isSafeInteger(value) ? { kind: 'number', value } : { kind: 'invalid' };
}

/** parseWholeNumber, also accepting one trailing đ, ₫, VNĐ or VND. */
export function parseVnd(text: string): TypedNumber {
  const trimmed = text.trim();
  if (trimmed === '') return { kind: 'empty' };
  const number = trimmed.replace(CURRENCY_SUFFIX, '');
  return number === '' ? { kind: 'invalid' } : parseWholeNumber(number);
}

export function toFieldNumber(parsed: TypedNumber): FieldNumber {
  if (parsed.kind === 'number') return parsed.value;
  return parsed.kind === 'empty' ? null : Number.NaN;
}

/** 10000 → "10.000". A fraction stored before the whole-VND rule is shown, not rounded: 10000.5 → "10.000,5". */
export function formatWholeNumber(value: number): string {
  const [whole, fraction] = String(Math.abs(value)).split('.');
  const grouped = whole.replace(/\B(?=(\d{3})+(?!\d))/g, '.');
  return (value < 0 ? '-' : '') + grouped + (fraction ? ',' + fraction : '');
}

/** Money from the API, such as 10000.00 sent as a JSON number. It is never parsed as typed text. */
export function vndFromServer(value: number | string | null | undefined): number | null {
  if (value == null || value === '') return null;
  const amount = typeof value === 'number' ? value : Number(value);
  return Number.isFinite(amount) ? amount : null;
}

/** True for a value that can be used in a calculation: not empty and not wrong. */
export function isUsableNumber(value: FieldNumber | undefined): value is number {
  return typeof value === 'number' && Number.isFinite(value);
}

/**
 * The only conversion from money to standard minutes: 10.000đ = 60 minutes, rounded half up. The server
 * rounds the same way (PlaytimeMinutes.forAmount) and refuses a sale whose minutes differ. Multiply first:
 * (10250 / 10000) * 60 is 61.49999999999999, which loses a minute.
 */
export function standardMinutesFor(amount: number): number {
  return Math.round((amount * 60) / 10000);
}

/**
 * The shortest sale of playtime. The server refuses less with the same message (TimePurchaseService).
 * The money is checked too, not only the minutes: 2.417đ to 2.499đ also round to 15 minutes.
 */
export const MIN_SALE_MINUTES = 15;
const MIN_SALE_AMOUNT = (MIN_SALE_MINUTES * 10000) / 60;
export const MIN_SALE_LIMITS: AmountLimits = {
  min: MIN_SALE_AMOUNT,
  minMessage: `Mua giờ tối thiểu là ${MIN_SALE_MINUTES} phút (${formatWholeNumber(MIN_SALE_AMOUNT)}đ).`,
};

interface AmountLimits {
  min: number;
  emptyMessage?: string;
  minMessage?: string;
}

/** The message for an amount field, or null when it can be sent. */
export function vndAmountError(value: FieldNumber | undefined, limits: AmountLimits): string | null {
  if (value == null) return limits.emptyMessage ?? 'Vui lòng nhập số tiền.';
  if (Number.isNaN(value)) return VND_FORMAT_MESSAGE;
  if (!isWholeVnd(value)) return WHOLE_VND_MESSAGE;
  if (value < limits.min) return limits.minMessage ?? `Số tiền tối thiểu là ${formatWholeNumber(limits.min)}đ.`;
  return null;
}

export function minutesError(value: FieldNumber | undefined, min: number): string | null {
  if (value == null) return 'Vui lòng nhập số phút.';
  if (!Number.isSafeInteger(value)) return MINUTES_FORMAT_MESSAGE;
  if (value < min) return `Số phút tối thiểu là ${min}.`;
  return null;
}

/** An antd Form rule built on vndAmountError. */
export function vndFormRule(limits: AmountLimits) {
  return {
    validator: (_rule: unknown, value: FieldNumber | undefined) => {
      const error = vndAmountError(value, limits);
      return error ? Promise.reject(new Error(error)) : Promise.resolve();
    },
  };
}
