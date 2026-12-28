package com.ToasterStudios.offgridblocks.entity;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.Frustum;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.entity.EntityRenderer;
import net.minecraft.client.render.entity.EntityRendererFactory;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import net.minecraft.util.hit.EntityHitResult;
import org.joml.Vector3f;

/**
 * The block itself is drawn by its paired BlockDisplay. All this draws is the thin black outline on
 * the block under the crosshair, turned to match, so you can see exactly what you're aiming at.
 */
public class OffGridBlockEntityRenderer extends EntityRenderer<OffGridBlockEntity> {

    public OffGridBlockEntityRenderer(EntityRendererFactory.Context ctx) {
        super(ctx);
    }

    @Override
    public Identifier getTexture(OffGridBlockEntity entity) {
        return Identifier.of("minecraft", "textures/misc/white.png");
    }

    @Override
    public boolean shouldRender(OffGridBlockEntity entity, Frustum frustum, double x, double y, double z) {
        MinecraftClient client = MinecraftClient.getInstance();
        return client.crosshairTarget instanceof EntityHitResult hit && hit.getEntity() == entity
                && !client.options.hudHidden;
    }

    @Override
    public void render(OffGridBlockEntity entity, float yaw, float tickDelta,
                       MatrixStack matrices, VertexConsumerProvider vertexConsumers, int light) {
        Vector3f origin = entity.getBlockOrigin();
        VertexConsumer lines = vertexConsumers.getBuffer(RenderLayer.getLines());
        matrices.push();
        matrices.translate(origin.x, origin.y, origin.z);
        matrices.multiply(entity.getBlockRotation());
        MatrixStack.Entry at = matrices.peek();
        // Same as vanilla's block outline: black at 40%.
        entity.getOutlineVoxelShape().forEachEdge((x0, y0, z0, x1, y1, z1) -> {
            Vector3f along = new Vector3f((float) (x1 - x0), (float) (y1 - y0), (float) (z1 - z0)).normalize();
            lines.vertex(at, (float) x0, (float) y0, (float) z0).color(0f, 0f, 0f, 0.4f).normal(at, along.x, along.y, along.z);
            lines.vertex(at, (float) x1, (float) y1, (float) z1).color(0f, 0f, 0f, 0.4f).normal(at, along.x, along.y, along.z);
        });
        matrices.pop();
    }
}
