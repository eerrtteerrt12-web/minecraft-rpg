package com.isekai.rpg.trial;

record MapProjection(String world, int minX, int minZ, int sourceWidth, int sourceDepth, double blocksPerPixel) {
    record Destination(int x, int z) {}
    record ImageRect(int left, int top, int width, int height) {}

    MapProjection {
        if (world.isBlank() || sourceWidth < 1 || sourceDepth < 1 || !Double.isFinite(blocksPerPixel)
                || blocksPerPixel <= 0 || minX + sourceWidth * blocksPerPixel > 30_000_000
                || minZ + sourceDepth * blocksPerPixel > 30_000_000
                || minX < -30_000_000 || minZ < -30_000_000) {
            throw new IllegalArgumentException("지도 월드, 원점, 범위 또는 축척이 잘못되었습니다.");
        }
    }

    ImageRect rect(int displayWidth, int displayHeight) {
        double scale = Math.min((double) displayWidth / sourceWidth, (double) displayHeight / sourceDepth);
        int width = Math.max(1, (int) Math.round(sourceWidth * scale));
        int height = Math.max(1, (int) Math.round(sourceDepth * scale));
        return new ImageRect((displayWidth - width) / 2, (displayHeight - height) / 2, width, height);
    }

    Destination destination(double x, double z, ImageRect rect) {
        double imageX = x - rect.left();
        double imageZ = z - rect.top();
        if (imageX < 0 || imageZ < 0 || imageX >= rect.width() || imageZ >= rect.height()) {
            return null;
        }
        return new Destination(
                minX + (int) Math.floor(imageX * sourceWidth * blocksPerPixel / rect.width()),
                minZ + (int) Math.floor(imageZ * sourceDepth * blocksPerPixel / rect.height()));
    }
}
