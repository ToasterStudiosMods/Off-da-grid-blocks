package com.ToasterStudios.offgridblocks.rail;

import com.ToasterStudios.offgridblocks.entity.OffGridBlockEntity;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.block.AbstractRailBlock;
import net.minecraft.block.BlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.vehicle.AbstractMinecartEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.List;

/**
 * Makes vanilla minecarts ride OFF-GRID rails. Vanilla handles the model, riding, and the item;
 * we only take over movement when a minecart is near off-grid rail blocks (which vanilla can't see).
 *
 * Movement is "rail hopping": each tick the cart heads toward the next off-grid rail ahead of it,
 * which naturally follows straights and curves without parsing rail shapes. Initial direction comes
 * from the line of the two nearest rails, oriented by the rider's facing.
 */
public final class OffGridRails {

    private OffGridRails() {}

    private static final double SPEED = 0.14;        // blocks per tick along the rail
    private static final double SEARCH = 2.2;        // how far to look for rails
    private static final double Y_SNAP = 0.35;       // how hard to pull the cart to rail height
    private static final double CENTER_PULL = 0.45;  // how hard to pull back onto the rail line

    public static void register() {
        ServerTickEvents.END_WORLD_TICK.register(OffGridRails::tickWorld);
    }

    private static void tickWorld(ServerWorld world) {
        List<AbstractMinecartEntity> carts = new ArrayList<>();
        for (Entity e : world.iterateEntities()) {
            if (e instanceof AbstractMinecartEntity cart) carts.add(cart);
        }
        for (AbstractMinecartEntity cart : carts) {
            controlCart(world, cart);
        }
    }

    private static boolean isRail(BlockState s) {
        return s.getBlock() instanceof AbstractRailBlock;
    }

    private static void controlCart(ServerWorld world, AbstractMinecartEntity cart) {
        Vec3d pos = cart.getPos();
        Box area = new Box(pos.subtract(SEARCH, SEARCH, SEARCH), pos.add(SEARCH, SEARCH, SEARCH));
        List<OffGridBlockEntity> rails = world.getEntitiesByClass(OffGridBlockEntity.class, area,
                e -> isRail(e.getRepresentedState()));

        if (rails.isEmpty()) {
            // Not on off-grid rails — let vanilla physics resume.
            if (cart.hasNoGravity()) cart.setNoGravity(false);
            return;
        }
        cart.setNoGravity(true);

        // Nearest rail (for height/centering).
        OffGridBlockEntity nearest = null;
        double nearestDist = Double.MAX_VALUE;
        for (OffGridBlockEntity r : rails) {
            double d = r.getBoundingBox().getCenter().squaredDistanceTo(pos);
            if (d < nearestDist) { nearestDist = d; nearest = r; }
        }
        Vec3d railCenter = nearest.getBoundingBox().getCenter();

        // Current heading from velocity; if stationary, derive it from the rail line + rider facing.
        Vec3d forward = new Vec3d(cart.getVelocity().x, 0, cart.getVelocity().z);
        if (forward.lengthSquared() < 1.0e-4) {
            // A stationary cart only starts rolling once a player rides it (so carts don't run off
            // on their own). Keep it parked at the rail otherwise.
            if (cart.getFirstPassenger() == null) {
                cart.setVelocity(Vec3d.ZERO);
                cart.setPosition(pos.x, MathHelper.lerp(Y_SNAP, pos.y, railCenter.y), pos.z);
                return;
            }
            forward = initialHeading(rails, pos, cart);
            if (forward == null) {
                cart.setVelocity(Vec3d.ZERO);
                return; // need a 2nd rail to know the line direction
            }
        }
        forward = forward.normalize();

        // Waypoint = the next rail center ahead of us (closest in the forward cone). We steer toward
        // it so the cart traces the actual rail path through curves, rather than flying straight.
        OffGridBlockEntity next = null;
        double bestScore = -1.0;
        for (OffGridBlockEntity r : rails) {
            Vec3d c = r.getBoundingBox().getCenter();
            Vec3d to = new Vec3d(c.x - pos.x, 0, c.z - pos.z);
            double dist = to.length();
            if (dist < 0.25) continue; // basically the rail we're on
            Vec3d dir = to.normalize();
            double align = dir.dotProduct(forward);
            if (align < 0.0) continue; // strictly behind us
            // Prefer well-aligned AND near rails; weight alignment heavily so curves (slightly off
            // axis) still win over a far rail that happens to be dead ahead.
            double score = align * 2.0 - dist * 0.5;
            if (score > bestScore) { bestScore = score; next = r; }
        }

        // Heading: steer toward the waypoint. Blend with current forward to keep it smooth, but
        // weight the waypoint more so tight curves are actually taken.
        Vec3d heading = forward;
        Vec3d waypoint = railCenter;
        if (next != null) {
            waypoint = next.getBoundingBox().getCenter();
            Vec3d to = new Vec3d(waypoint.x - pos.x, 0, waypoint.z - pos.z);
            if (to.lengthSquared() > 1.0e-4) {
                heading = forward.multiply(0.35).add(to.normalize().multiply(0.65)).normalize();
            }
        }

        // Advance along the heading.
        double newX = pos.x + heading.x * SPEED;
        double newZ = pos.z + heading.z * SPEED;

        // PERPENDICULAR CENTERING: pull the cart back onto the line that runs through the nearest
        // rail along the heading, so it doesn't drift off the track / cut corners on curves.
        Vec3d toRail = new Vec3d(railCenter.x - newX, 0, railCenter.z - newZ);
        double alongAmt = toRail.dotProduct(heading);
        Vec3d perp = toRail.subtract(heading.multiply(alongAmt)); // component off the rail line
        newX += perp.x * CENTER_PULL;
        newZ += perp.z * CENTER_PULL;

        double newY = MathHelper.lerp(Y_SNAP, pos.y, railCenter.y); // ride at rail height (slopes)

        cart.setPosition(newX, newY, newZ);
        cart.setVelocity(heading.x * SPEED, 0.0, heading.z * SPEED);
        cart.velocityModified = true;
    }

    /** Direction to start rolling: along the line of the two nearest rails, oriented by the rider. */
    private static Vec3d initialHeading(List<OffGridBlockEntity> rails, Vec3d pos, AbstractMinecartEntity cart) {
        if (rails.size() < 2) return null;
        OffGridBlockEntity a = null, b = null;
        double da = Double.MAX_VALUE, db = Double.MAX_VALUE;
        for (OffGridBlockEntity r : rails) {
            double d = r.getBoundingBox().getCenter().squaredDistanceTo(pos);
            if (d < da) { db = da; b = a; da = d; a = r; }
            else if (d < db) { db = d; b = r; }
        }
        if (a == null || b == null) return null;
        Vec3d line = b.getBoundingBox().getCenter().subtract(a.getBoundingBox().getCenter());
        line = new Vec3d(line.x, 0, line.z);
        if (line.lengthSquared() < 1.0e-4) return null;
        line = line.normalize();

        // Orient by the rider's look so the cart rolls the way they face.
        if (cart.getFirstPassenger() instanceof PlayerEntity p) {
            Vec3d look = new Vec3d(p.getRotationVector().x, 0, p.getRotationVector().z);
            if (look.lengthSquared() > 1.0e-4 && look.normalize().dotProduct(line) < 0) {
                line = line.multiply(-1);
            }
        }
        return line;
    }
}
