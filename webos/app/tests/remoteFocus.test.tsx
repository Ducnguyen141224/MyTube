import { act } from 'react';
import { createRoot } from 'react-dom/client';
import { expect, it } from 'vitest';
import { Focusable } from '../src/components/Focusable';
import { focusManager } from '../src/lib/spatialNav';

it('keeps D-pad focus when a card scrolls under a stationary pointer', () => {
  const host = document.createElement('div');
  document.body.appendChild(host);
  const root = createRoot(host);
  const env = globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT?: boolean };
  const prior = env.IS_REACT_ACT_ENVIRONMENT;
  env.IS_REACT_ACT_ENVIRONMENT = true;
  try {
    act(() => root.render(<><Focusable focusId="first">A</Focusable><Focusable focusId="second">B</Focusable></>));
    focusManager.focus('first');
    const second = host.querySelectorAll('button')[1];
    second.dispatchEvent(new MouseEvent('mouseover', { bubbles: true }));
    expect(focusManager.getFocusedId()).toBe('first');
    second.dispatchEvent(new MouseEvent('mousemove', { bubbles: true, clientX: 40 }));
    expect(focusManager.getFocusedId()).toBe('second');
    expect(focusManager.getInputMode()).toBe('pointer');
  } finally {
    act(() => root.unmount());
    env.IS_REACT_ACT_ENVIRONMENT = prior;
    host.remove();
    focusManager.setInputMode('remote');
  }
});
