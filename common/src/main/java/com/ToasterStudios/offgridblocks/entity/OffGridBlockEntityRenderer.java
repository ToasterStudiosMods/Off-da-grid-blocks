package com.ToasterStudios.offgridblocks.entity;

import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.entity.EntityRenderer;
import net.minecraft.client.render.entity.EntityRendererFactory;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;

/**
 * The collision entity is invisible — its paired BlockDisplay handles visuals.
 * This renderer is a no-op but must exist so the client doesn't fall back to a missing-texture renderer.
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
    public void render(OffGridBlockEntity entity, float yaw, float tickDelta,
                       MatrixStack matrices, VertexConsumerProvider vertexConsumers, int light) {
        // Intentionally empty — visuals come from the linked BlockDisplay.
    }

    @Override
    public boolean shouldRender(OffGridBlockEntity entity, net.minecraft.client.render.Frustum frustum,
                                double cameraX, double cameraY, double cameraZ) {
        return false;
    }
}
