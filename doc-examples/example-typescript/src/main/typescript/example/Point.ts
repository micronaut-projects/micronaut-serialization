import { Introspected } from "java:io.micronaut.core.annotation";
import type { int } from "micronaut";

@Introspected
export class Point {
    private constructor(private readonly x: int, private readonly y: int) {
    }

    coords(): int[] {
        return [this.x, this.y];
    }

    static valueOf(x: int, y: int): Point {
        return new Point(x, y);
    }
}
