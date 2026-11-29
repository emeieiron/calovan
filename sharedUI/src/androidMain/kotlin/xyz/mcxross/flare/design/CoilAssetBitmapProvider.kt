package xyz.mcxross.flare.design

import android.content.Context
import android.graphics.Bitmap
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Scale
import coil3.toBitmap

object CoilAssetBitmapProvider : AndroidAssetBitmapProvider {
  override suspend fun loadBitmap(
    context: Context,
    url: String,
    sha256: String?,
    sizePx: Int,
  ): Bitmap? {
    val cacheKey = sha256?.let { "$url#sha256=$it" }
    val request =
      ImageRequest.Builder(context)
        .data(url)
        .size(sizePx, sizePx)
        .scale(Scale.FIT)
        .allowHardware(false)
        .apply {
          if (cacheKey != null) {
            memoryCacheKey(cacheKey)
            diskCacheKey(cacheKey)
            extras[AssetSha256ExtraKey] = sha256
          }
        }
        .build()
    val result = SingletonImageLoader.get(context).execute(request)
    return (result as? SuccessResult)?.image?.toBitmap()
  }
}
