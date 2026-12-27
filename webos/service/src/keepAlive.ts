/**
 * Keeps the LG webOS JS service alive via com.palm.activitymanager while active
 * playback or LAN Cast is running (webOS shuts idle JS services down after ~5 s).
 * Degrades cleanly in local Node dev/test mode.
 */
interface LunaServiceLike {
  activityManager?: {
    create?: (
      options: Record<string, unknown>,
      cb?: (activity: unknown) => void,
    ) => unknown;
    complete?: (activity: unknown, cb?: () => void) => void;
  };
  call?: (
    uri: string,
    payload: Record<string, unknown>,
    cb?: (msg: { payload?: Record<string, unknown> }) => void,
  ) => { cancel?: () => void } | undefined;
}

const ACTIVITY_NAME = 'com.mytube.tv.service.keepalive';

export class KeepAlive {
  private active = false;
  private activityHandle: { cancel?: () => void } | null = null;
  private activityId: number | null = null;
  private mode: 'webos' | 'dev' = 'dev';
  private service: LunaServiceLike | null = null;

  attach(service: LunaServiceLike | null, mode: 'webos' | 'dev'): void {
    this.service = service;
    this.mode = mode;
  }

  setActive(active: boolean, _reason = 'playback'): { active: boolean; activityId?: number; mode: 'webos' | 'dev' } {
    if (active === this.active) {
      return {
        active: this.active,
        ...(this.activityId !== null ? { activityId: this.activityId } : {}),
        mode: this.mode,
      };
    }

    if (active) {
      this.active = true;
      if (this.mode === 'webos' && this.service && typeof this.service.call === 'function') {
        try {
          const handle = this.service.call(
            'luna://com.palm.activitymanager/create',
            {
              activity: {
                name: ACTIVITY_NAME,
                description: 'MyTube playback / LAN cast keep-alive',
                type: { foreground: true, continuous: true },
                schedule: { interval: '00:05:00' },
                explicit: true,
              },
              start: true,
              replace: true,
              subscribe: true,
            },
            (msg) => {
              const id = msg && msg.payload && typeof msg.payload.activityId === 'number'
                ? msg.payload.activityId
                : null;
              if (id !== null) this.activityId = id;
            },
          );
          this.activityHandle = handle || null;
        } catch {
          // Non-fatal fallback
        }
      }
    } else {
      this.active = false;
      if (this.mode === 'webos' && this.service && typeof this.service.call === 'function') {
        try {
          if (this.activityHandle && typeof this.activityHandle.cancel === 'function') {
            this.activityHandle.cancel();
          }
          if (this.activityId !== null) {
            this.service.call('luna://com.palm.activitymanager/complete', {
              activityId: this.activityId,
            });
          } else {
            this.service.call('luna://com.palm.activitymanager/cancel', {
              activityName: ACTIVITY_NAME,
            });
          }
        } catch {
          // Ignore teardown errors
        }
      }
      this.activityHandle = null;
      this.activityId = null;
    }

    return {
      active: this.active,
      ...(this.activityId !== null ? { activityId: this.activityId } : {}),
      mode: this.mode,
    };
  }

  isActive(): boolean {
    return this.active;
  }
}

export const keepAlive = new KeepAlive();
