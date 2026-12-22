package dev.olympus.server;

/**
 * Vanilla survival arithmetic for the estimates. Written from the game's published rules, not read from a server,
 * so everything computed with it is reported as {@link Card.Source#MODEL}.
 */
final class Rules {
    private Rules() {}

    /** Indexed by {@code FieldTools.tier}: hand, wooden, stone, copper, iron, diamond, netherite. */
    private static final double[] SPEED = {1, 2, 4, 5, 6, 8, 9};
    private static final int[] USES = {0, 59, 131, 190, 250, 1561, 2031};
    static final double LOG = 2, STONE = 1.5, ORE = 3, TABLE = 2.5, FURNACE = 3.5;
    /** The client waits this long after each block that did not break instantly. */
    private static final int BREAK_DELAY = 5;
    /** Face the spot, place the station and open it. */
    static final int PLACE = 10;
    /** Walk onto a drop beside the worker. */
    static final int PICKUP = 10;
    static final int EAT = 32;
    static final double SPRINT_EXHAUSTION = 0.1;
    static final double EXHAUSTION_PER_POINT = 4;

    static int uses(int tier) { return USES[tier]; }

    static int breakTicks(double hardness, int tier, boolean drops) {
        return (int) Math.ceil(hardness * (drops ? 30 : 100) / SPEED[tier] - 1e-9) + BREAK_DELAY;
    }

    /** Blocks per tick at a steady sprint on level ground, from the production motion model. */
    static double sprint() { return Stride.steadySprint() + Stride.SPRINT_ACCEL; }

    /** Vanilla walking speed. Walking costs no food. */
    static final double WALK = 4.317 / 20;

    /** Food points, saturation included, spent on a sprint of this length. */
    static double hunger(double blocks) { return blocks * SPRINT_EXHAUSTION / EXHAUSTION_PER_POINT; }

    record Food(int nutrition, double saturation) {}

    static Food food(String id) {
        return switch (id) {
            case "bread", "baked_potato" -> new Food(5, 6);
            case "cooked_beef", "cooked_porkchop" -> new Food(8, 12.8);
            case "cooked_mutton" -> new Food(6, 9.6);
            case "cooked_chicken" -> new Food(6, 7.2);
            case "cooked_rabbit" -> new Food(5, 6);
            case "apple" -> new Food(4, 2.4);
            case "carrot" -> new Food(3, 3.6);
            case "cookie" -> new Food(2, 0.4);
            default -> throw new IllegalArgumentException("No food values for " + id);
        };
    }

    /** The player's food, saturation and natural healing. */
    static final class Hunger {
        int food;
        double saturation, health, exhaustion;
        private int timer;

        Hunger(int food, double saturation, double health) {
            this.food = food;
            this.saturation = saturation;
            this.health = health;
        }

        void tick(double exhausted) {
            exhaustion += exhausted;
            if (exhaustion > EXHAUSTION_PER_POINT) {
                exhaustion -= EXHAUSTION_PER_POINT;
                if (saturation > 0) saturation = Math.max(0, saturation - 1);
                else food = Math.max(0, food - 1);
            }
            boolean hurt = health < 20;
            if (hurt && food >= 20 && saturation > 0) {
                if (++timer >= 10) {
                    double spent = Math.min(saturation, 6);
                    heal(spent / 6, spent);
                }
            } else if (hurt && food >= 18) {
                if (++timer >= 80) heal(1, 6);
            } else if (food <= 0) {
                if (++timer >= 80) {
                    timer = 0;
                    health = Math.max(1, health - 1);
                }
            } else timer = 0;
        }

        private void heal(double amount, double cost) {
            timer = 0;
            health = Math.min(20, health + amount);
            exhaustion += cost;
        }

        void eat(Food meal) {
            food = Math.min(20, food + meal.nutrition());
            saturation = Math.min(food, saturation + meal.saturation());
        }
    }
}
