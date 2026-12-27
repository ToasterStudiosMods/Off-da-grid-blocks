package com.ToasterStudios.offgridblocks.client;

import com.ToasterStudios.offgridblocks.entity.OffGridBlockEntity;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * The block itself is drawn by its paired BlockDisplay. All this draws is the thin black outline on
 * the block under the crosshair, turned to match, so you can see exactly what you're aiming at.
 */
public class OffGridBlockEntityRenderer
        extends EntityRenderer<OffGridBlockEntity, OffGridBlockEntityRenderer.State> {

    /** Vanilla's block outline: black at 40%. */
    private static final int OUTLINE_COLOR = 0x66000000;

    public static class State extends EntityRenderState {
        VoxelShape shape = Shapes.empty();
        final Quaternionf rotation = new Quaternionf();
        final Vector3f origin = new Vector3f();
    }

    public OffGridBlockEntityRenderer(EntityRendererProvider.Context context) {
        super(context);
    }

    private static boolean isAimedAt(OffGridBlockEntity entity) {
        Minecraft client = Minecraft.getInstance();
        return client.hitResult instanceof EntityHitResult hit && hit.getEntity() == entity
                && !client.gui.hud.isHidden();
    }

    @Override
    public boolean shouldRender(OffGridBlockEntity entity, Frustum frustum, double x, double y, double z, float partialTicks) {
        return isAimedAt(entity);
    }

    @Override
    public State createRenderState() {
        return new State();
    }

    @Override
    public void extractRenderState(OffGridBlockEntity entity, State state, float partialTicks) {
        super.extractRenderState(entity, state, partialTicks);
        state.shape = entity.getOutlineVoxelShape();
        state.rotation.set(entity.getBlockRotation());
        state.origin.set(entity.getBlockOrigin());
    }

    @Override
    public void submit(State state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
        if (state.shape.isEmpty()) return;
        float width = Minecraft.getInstance().gameRenderer.gameRenderState().windowRenderState.appropriateLineWidth;
        poseStack.pushPose();
        poseStack.translate(state.origin.x, state.origin.y, state.origin.z);
        poseStack.mulPose(new Matrix4f().rotation(state.rotation));
        collector.submitShapeOutline(poseStack, state.shape, RenderTypes.lines(), OUTLINE_COLOR, width, false);
        poseStack.popPose();
    }
}
