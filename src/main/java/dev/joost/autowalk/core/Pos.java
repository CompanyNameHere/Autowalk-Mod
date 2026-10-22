package dev.joost.autowalk.core;

public record Pos(int x, int y, int z) {
    /** Goal Y meaning "any height": the map only knows x/z. */
    public static final int ANY_Y = Integer.MIN_VALUE;

    public static Pos anyY(int x, int z) {
        return new Pos(x, ANY_Y, z);
    }

    public boolean isAnyY() {
        return y == ANY_Y;
    }

    public double centerX() {
        return x + 0.5;
    }

    public double centerZ() {
        return z + 0.5;
    }

    @Override
    public String toString() {
        return x + "," + (isAnyY() ? "*" : String.valueOf(y)) + "," + z;
    }
}
