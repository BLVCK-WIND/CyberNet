import React, { useState } from 'react';
import { Input } from 'antd';
import type { InputProps } from 'antd';
import {
  formatWholeNumber, parseVnd, parseWholeNumber, toFieldNumber,
  type FieldNumber, type TypedNumber,
} from '@/utils/vndAmount';

export type NumberFieldProps = Omit<InputProps, 'value' | 'onChange' | 'type'> & {
  /** A number, null when empty, NaN when the text is not a valid number (see FieldNumber). */
  value?: FieldNumber;
  onChange?: (value: FieldNumber) => void;
  /** Shown under the field once the field has been left, or at once when showError is set. */
  error?: string | null;
  showError?: boolean;
};

const textFor = (value: FieldNumber | undefined) =>
  value == null || Number.isNaN(value) ? '' : formatWholeNumber(value);

// A text field, not type="number": the browser would read "10.000" by its own rules and quietly
// drop text it cannot read. The text is kept exactly as typed, so the caret never jumps, and is
// shown as 10.000 only when the field is left.
function useNumberField(
  { value, onChange, onBlur, error, showError = false, status, ...inputProps }: NumberFieldProps,
  parse: (text: string) => TypedNumber,
) {
  const [text, setText] = useState(() => textFor(value));
  // The value the text stands for. A different value from the parent (a preset, a reset, server
  // data) replaces the text; the parent echoing back what was just typed does not.
  const [shownValue, setShownValue] = useState(value);
  const [left, setLeft] = useState(false);
  if (!Object.is(value, shownValue)) {
    setShownValue(value);
    if (!Number.isNaN(value)) setText(textFor(value));
  }

  const visibleError = error && (left || showError) ? error : null;
  return (
    <>
      <Input
        {...inputProps}
        inputMode="numeric"
        autoComplete="off"
        value={text}
        status={visibleError ? 'error' : status}
        aria-invalid={visibleError ? true : undefined}
        onChange={(event) => {
          const next = toFieldNumber(parse(event.target.value));
          setText(event.target.value);
          setShownValue(next);
          onChange?.(next);
        }}
        onBlur={(event) => {
          const parsed = parse(text);
          if (parsed.kind === 'number') setText(formatWholeNumber(parsed.value));
          setLeft(true);
          onBlur?.(event);
        }}
      />
      {visibleError && <span role="alert" className="text-[11px] text-danger block mt-1">{visibleError}</span>}
    </>
  );
}

/** An amount in VND: 10000, 10.000, 10,000 or 10.000đ. */
export const VndAmountInput: React.FC<NumberFieldProps> = (props) => useNumberField(props, parseVnd);

/** A whole number such as minutes, with the same grouping rules and no currency sign. */
export const WholeNumberInput: React.FC<NumberFieldProps> = (props) => useNumberField(props, parseWholeNumber);
