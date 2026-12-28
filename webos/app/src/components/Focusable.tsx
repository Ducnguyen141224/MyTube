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
  onMouseMove,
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
      onMouseMove={(e) => {
        // Scrolling with the D-pad fires mouseenter under a stationary Magic Remote pointer.
        if (focusManager.getFocusedId() !== focusId || focusManager.getInputMode() !== 'pointer') {
          focusManager.focus(focusId, { fromPointer: true, scroll: false });
          onFocusItem?.();
        }
        onMouseMove?.(e);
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
