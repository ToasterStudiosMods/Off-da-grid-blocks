package com.ToasterStudios.offgridblocks.rail;

import com.ToasterStudios.offgridblocks.entity.OffGridBlockEntity;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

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

    /** Called by each loader at the end of every level tick. */
    public static void tickLevel(ServerLevel world) {
        List<AbstractMinecart> carts = new ArrayList<>();
        for (Entity e : world.getAllEntities()) {
            if (e instanceof AbstractMinecart cart) carts.add(cart);
        }
        for (AbstractMinecart cart : carts) {
            controlCart(world, cart);
        }
    }

    private static boolean isRail(BlockState s) {
        return s.getBlock() instanceof BaseRailBlock;
    }

    private static void controlCart(ServerLevel world, AbstractMinecart cart) {
        Vec3 pos = cart.position();
        AABB area = new AABB(pos.subtract(SEARCH, SEARCH, SEARCH), pos.add(SEARCH, SEARCH, SEARCH));
        List<OffGridBlockEntity> rails = OffGridBlockEntity.find(world, area,
                e -> isRail(e.getRepresentedState()));

        if (rails.isEmpty()) {
            // Not on off-grid rails — let vanilla physics resume.
            if (cart.isNoGravity()) cart.setNoGravity(false);
            return;
        }
        cart.setNoGravity(true);

        // Nearest rail (for height/centering).
        OffGridBlockEntity nearest = null;
        double nearestDist = Double.MAX_VALUE;
        for (OffGridBlockEntity r : rails) {
            double d = r.getBlockCenter().distanceToSqr(pos);
            if (d < nearestDist) { nearestDist = d; nearest = r; }
        }
        Vec3 railCenter = nearest.getBlockCenter();

        // Current heading from velocity; if stationary, derive it from the rail line + rider facing.
        Vec3 forward = new Vec3(cart.getDeltaMovement().x, 0, cart.getDeltaMovement().z);
        if (forward.lengthSqr() < 1.0e-4) {
            // A stationary cart only starts rolling once a player rides it (so carts don't run off
            // on their own). Keep it parked at the rail otherwise.
            if (cart.getFirstPassenger() == null) {
                cart.setDeltaMovement(Vec3.ZERO);
                cart.setPos(pos.x, Mth.lerp(Y_SNAP, pos.y, railCenter.y), pos.z);
                return;
            }
            forward = initialHeading(rails, pos, cart);
            if (forward == null) {
                cart.setDeltaMovement(Vec3.ZERO);
                return; // need a 2nd rail to know the line direction
            }
        }
        forward = forward.normalize();

        // Waypoint = the next rail center ahead of us (closest in the forward cone). We steer toward
        // it so the cart traces the actual rail path through curves, rather than flying straight.
        OffGridBlockEntity next = null;
        double bestScore = -1.0;
        for (OffGridBlockEntity r : rails) {
            Vec3 c = r.getBlockCenter();
            Vec3 to = new Vec3(c.x - pos.x, 0, c.z - pos.z);
            double dist = to.length();
            if (dist < 0.25) continue; // basically the rail we're on
            Vec3 dir = to.normalize();
            double align = dir.dot(forward);
            if (align < 0.0) continue; // strictly behind us
            // Prefer well-aligned AND near rails; weight alignment heavily so curves (slightly off
            // axis) still win over a far rail that happens to be dead ahead.
            double score = align * 2.0 - dist * 0.5;
            if (score > bestScore) { bestScore = score; next = r; }
        }

        // Heading: steer toward the waypoint. Blend with current forward to keep it smooth, but
        // weight the waypoint more so tight curves are actually taken.
        Vec3 heading = forward;
        Vec3 waypoint = railCenter;
        if (next != null) {
            waypoint = next.getBlockCenter();
            Vec3 to = new Vec3(waypoint.x - pos.x, 0, waypoint.z - pos.z);
            if (to.lengthSqr() > 1.0e-4) {
                heading = forward.scale(0.35).add(to.normalize().scale(0.65)).normalize();
            }
        }

        // Advance along the heading.
        double newX = pos.x + heading.x * SPEED;
        double newZ = pos.z + heading.z * SPEED;

        // PERPENDICULAR CENTERING: pull the cart back onto the line that runs through the nearest
        // rail along the heading, so it doesn't drift off the track / cut corners on curves.
        Vec3 toRail = new Vec3(railCenter.x - newX, 0, railCenter.z - newZ);
        double alongAmt = toRail.dot(heading);
        Vec3 perp = toRail.subtract(heading.scale(alongAmt)); // component off the rail line
        newX += perp.x * CENTER_PULL;
        newZ += perp.z * CENTER_PULL;

        double newY = Mth.lerp(Y_SNAP, pos.y, railCenter.y); // ride at rail height (slopes)

        cart.setPos(newX, newY, newZ);
        cart.setDeltaMovement(heading.x * SPEED, 0.0, heading.z * SPEED);
        cart.needsSync = true;
    }

    /** Direction to start rolling: along the line of the two nearest rails, oriented by the rider. */
    private static Vec3 initialHeading(List<OffGridBlockEntity> rails, Vec3 pos, AbstractMinecart cart) {
        if (rails.size() < 2) return null;
        OffGridBlockEntity a = null, b = null;
        double da = Double.MAX_VALUE, db = Double.MAX_VALUE;
        for (OffGridBlockEntity r : rails) {
            double d = r.getBlockCenter().distanceToSqr(pos);
            if (d < da) { db = da; b = a; da = d; a = r; }
            else if (d < db) { db = d; b = r; }
        }
        if (a == null || b == null) return null;
        Vec3 line = b.getBlockCenter().subtract(a.getBlockCenter());
        line = new Vec3(line.x, 0, line.z);
        if (line.lengthSqr() < 1.0e-4) return null;
        line = line.normalize();

        // Orient by the rider's look so the cart rolls the way they face.
        if (cart.getFirstPassenger() instanceof Player p) {
            Vec3 look = new Vec3(p.getLookAngle().x, 0, p.getLookAngle().z);
            if (look.lengthSqr() > 1.0e-4 && look.normalize().dot(line) < 0) {
                line = line.scale(-1);
            }
        }
        return line;
    }
}
