import React, { useEffect, useRef } from 'react';
import { focusManager } from '../lib/spatialNav';

interface FocusableProps
  extends Omit<React.ButtonHTMLAttributes<HTMLButtonElement>, 'onFocus'> {
  focusId: string;
  scope?: string;
  className?: string;
  onFocusItem?: () => void;
  children: React.ReactNode;
}

export const Focusable: React.FC<FocusableProps> = ({
  focusId,
  scope = 'main',
  className = '',
  onFocusItem,
  onClick,
  onMouseEnter,
  children,
  ...rest
}) => {
  const ref = useRef<HTMLButtonElement | null>(null);

  useEffect(() => {
    const el = ref.current;
    if (!el) return;
    return focusManager.register(focusId, scope, el);
  }, [focusId, scope]);

  return (
    <button
      ref={ref}
      type="button"
      tabIndex={-1}
      className={`tv-focusable ${className}`}
      onMouseEnter={(e) => {
        focusManager.focus(focusId, { fromPointer: true, scroll: false });
        onFocusItem?.();
        onMouseEnter?.(e);
      }}
      onFocus={() => {
        onFocusItem?.();
      }}
      onClick={(e) => {
        focusManager.focus(focusId, { fromPointer: false, scroll: false });
        onClick?.(e);
      }}
      {...rest}
    >
      {children}
    </button>
  );
};
