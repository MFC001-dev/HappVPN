import { Node, getNodeTag } from "./Models.js";
import { NodeSortOrder } from "./Settings.js";

export class NodeSort {
  static sort(
    nodes: Node[],
    delayOf: (node: Node) => number | null | undefined,
    order: NodeSortOrder
  ): Node[] {
    switch (order) {
      case NodeSortOrder.DEFAULT:
        return [...nodes];

      case NodeSortOrder.NAME:
        return [...nodes].sort((a, b) => NodeSort.compareNatural(getNodeTag(a), getNodeTag(b)));

      case NodeSortOrder.PING:
        return [...nodes].sort((a, b) => {
          const delayA = delayOf(a);
          const delayB = delayOf(b);
          const rankA = NodeSort.rank(delayA);
          const rankB = NodeSort.rank(delayB);
          if (rankA !== rankB) {
            return rankA - rankB;
          }
          return NodeSort.compareNatural(getNodeTag(a), getNodeTag(b));
        });

      default:
        return [...nodes];
    }
  }

  private static rank(delay?: number | null): number {
    if (delay === null || delay === undefined) {
      return Number.MAX_SAFE_INTEGER - 1;
    }
    if (delay < 0) {
      return Number.MAX_SAFE_INTEGER;
    }
    return delay;
  }

  static compareNatural(left: string, right: string): number {
    let i = 0;
    let j = 0;
    const a = left.trim();
    const b = right.trim();

    while (i < a.length && j < b.length) {
      const ca = a[i];
      const cb = b[j];

      if (NodeSort.isDigit(ca) && NodeSort.isDigit(cb)) {
        let endA = i;
        while (endA < a.length && NodeSort.isDigit(a[endA])) endA++;

        let endB = j;
        while (endB < b.length && NodeSort.isDigit(b[endB])) endB++;

        let numA = a.substring(i, endA).replace(/^0+/, "");
        if (numA.length === 0) numA = "0";

        let numB = b.substring(j, endB).replace(/^0+/, "");
        if (numB.length === 0) numB = "0";

        if (numA.length !== numB.length) {
          return numA.length - numB.length;
        }
        if (numA !== numB) {
          return numA < numB ? -1 : 1;
        }

        i = endA;
        j = endB;
      } else {
        const la = ca.toLowerCase();
        const lb = cb.toLowerCase();
        if (la !== lb) {
          return la < lb ? -1 : 1;
        }
        i++;
        j++;
      }
    }

    return (a.length - i) - (b.length - j);
  }

  private static isDigit(ch: string): boolean {
    return ch >= "0" && ch <= "9";
  }
}
