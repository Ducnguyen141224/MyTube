/**
 * Monotonic request generation guard to prevent stale async responses
 * from overwriting newer chip/tab/search results (W06 / W17).
 */
export class RequestGuard {
  private seq = 0;

  next(): number {
    this.seq += 1;
    return this.seq;
  }

  isLatest(id: number): boolean {
    return id === this.seq;
  }

  invalidate(): void {
    this.seq += 1;
  }
}
