/*
 * SkyTube
 * Copyright (C) 2019  Ramon Mifsud
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation (version 3 of the License).
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */

package free.rm.skytube.gui;

import android.app.ActivityManager;
import android.content.Context;

import androidx.annotation.NonNull;

import com.bumptech.glide.GlideBuilder;
import com.bumptech.glide.annotation.GlideModule;
import com.bumptech.glide.load.DecodeFormat;
import com.bumptech.glide.load.engine.bitmap_recycle.LruBitmapPool;
import com.bumptech.glide.load.engine.cache.InternalCacheDiskCacheFactory;
import com.bumptech.glide.load.engine.cache.LruResourceCache;
import com.bumptech.glide.module.AppGlideModule;
import com.bumptech.glide.request.RequestOptions;

@GlideModule
public final class SkyTubeGlideModule extends AppGlideModule {

    private static final long DISK_CACHE_SIZE_BYTES = 40L * 1024L * 1024L; // 40 MB
    private static final long LOW_RAM_MEMORY_CACHE_BYTES = 16L * 1024L * 1024L; // 16 MB
    private static final long NORMAL_MEMORY_CACHE_BYTES = 24L * 1024L * 1024L; // 24 MB
    private static final long LOW_RAM_BITMAP_POOL_BYTES = 12L * 1024L * 1024L; // 12 MB
    private static final long NORMAL_BITMAP_POOL_BYTES = 16L * 1024L * 1024L; // 16 MB

    @Override
    public void applyOptions(@NonNull Context context, @NonNull GlideBuilder builder) {
        ActivityManager activityManager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        boolean isLowRamBox = activityManager != null
                && (activityManager.isLowRamDevice() || activityManager.getMemoryClass() <= 128);

        long memCacheSize = isLowRamBox ? LOW_RAM_MEMORY_CACHE_BYTES : NORMAL_MEMORY_CACHE_BYTES;
        long bitmapPoolSize = isLowRamBox ? LOW_RAM_BITMAP_POOL_BYTES : NORMAL_BITMAP_POOL_BYTES;

        builder.setMemoryCache(new LruResourceCache(memCacheSize));
        builder.setBitmapPool(new LruBitmapPool(bitmapPoolSize));
        builder.setDiskCache(new InternalCacheDiskCacheFactory(context, "ktv_thumb_cache", DISK_CACHE_SIZE_BYTES));

        // RGB_565 halves thumbnail RAM usage on 1GB-2GB ARMv7 boxes and avoids hardware bitmap quirks on Android 8-9
        builder.setDefaultRequestOptions(
                new RequestOptions()
                        .format(DecodeFormat.PREFER_RGB_565)
                        .disallowHardwareConfig()
        );
    }

    @Override
    public boolean isManifestParsingEnabled() {
        return false;
    }
}
