package dev.joost.autowalk.backend;

import dev.joost.autowalk.core.Controls;
import dev.joost.autowalk.core.Navigator;
import dev.joost.autowalk.core.PlayerState;
import dev.joost.autowalk.core.Pos;
import dev.joost.autowalk.core.WorldView;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.minecraft.client.player.Input;
import net.minecraft.client.player.LocalPlayer;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;

/** Our own planner ({@link Navigator}) driving the player through vanilla movement input. Kept as fallback and as a benchmark. */
public final class OwnSession implements WalkSession {
    /** One worker: path searches never overlap and never touch the game thread. */
    private static final ExecutorService PLANNER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "autowalk-planner");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    });

    private final Navigator nav;
    private Controls controls = Controls.NONE;
    private final Pos goal;

    public OwnSession(WorldView view, Pos goal, int radius) {
        this.goal = goal;
        this.nav = new Navigator(view, goal, radius, Navigator.DEFAULT_MAX_NODES, PLANNER);
    }

    public Navigator navigator() {
        return nav;
    }

    @Override public String backendName() { return "own"; }
    @Override public Pos goal() { return goal; }

    @Override
    public State state() {
        return switch (nav.status()) {
            case RUNNING -> State.RUNNING;
            case ARRIVED -> State.ARRIVED;
            case FAILED -> State.FAILED;
        };
    }

    @Override public String detail() { return nav.failReason(); }

    @Override
    public void clientTick(LocalPlayer p) {
        controls = nav.status() == Navigator.Status.RUNNING
                ? nav.tick(new PlayerState(p.getX(), p.getY(), p.getZ(), p.onGround(), p.getYRot(), p.isInWater()))
                : Controls.NONE;
    }

    @Override
    public void movementInput(MovementInputUpdateEvent event) {
        if (nav.status() != Navigator.Status.RUNNING) return;
        LocalPlayer p = (LocalPlayer) event.getEntity();
        Input in = event.getInput();
        // Travel is world-space and never touches the camera: convert the heading into inputs relative to wherever
        // the view currently points (mouse, cinematic camera, whatever). Third person behaves identically.
        float fwd = controls.forwardInput(p.getYRot());
        float left = controls.leftInput(p.getYRot());
        in.forwardImpulse = fwd;
        in.leftImpulse = left;
        in.up = fwd > 0.01f;
        in.down = fwd < -0.01f;
        in.left = left > 0.01f;
        in.right = left < -0.01f;
        in.jumping = controls.jump();
        p.setSprinting(controls.sprint() && p.getFoodData().getFoodLevel() > 6);
    }

    @Override
    public float heading(LocalPlayer player) {
        return controls.move() ? controls.heading() : Float.NaN;
    }

    @Override
    public double[] pointAhead(LocalPlayer player, int nodes) {
        var path = nav.path();
        if (path.isEmpty()) return null;
        Pos p = path.get(Math.min(path.size() - 1, nav.pathIndex() + nodes));
        return new double[] {p.centerX(), p.y(), p.centerZ()};
    }

    @Override public void stop() { controls = Controls.NONE; }
    @Override public List<String> events() { return nav.events(); }
    @Override public int replans() { return nav.replans(); }
    @Override public double maxPlanMillis() { return nav.maxPlanMillis(); }
    @Override public String pathAhead() { return nav.pathAhead(); }
    @Override public Controls controls() { return controls; }

    @Override
    public String progress(LocalPlayer p) {
        String mode = p.isInWater() ? "swimming" : p.isSprinting() ? "sprinting" : p.onGround() ? "walking" : "airborne";
        return String.format("own | %s | at %.0f,%.0f,%.0f | node %d/%d%s | heading %.0f view %.0f | best approach %.0f",
                mode, p.getX(), p.getY(), p.getZ(), nav.pathIndex(), nav.pathLength(), nav.pathIsComplete() ? "" : " (partial)",
                controls.heading(), p.getYRot(), nav.bestApproach() == Double.MAX_VALUE ? -1 : nav.bestApproach());
    }
}
