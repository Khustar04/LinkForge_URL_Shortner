import capsule from "./empty-state-capsule.webp";
import analytics from "./analytics-prism.webp";
import portal from "./portal-tile.webp";

// Owner-generated in Google Stitch for LinkForge, project 11776658266509771028.
// WebP derivatives (libwebp quality 94). Original PNGs retain their C2PA metadata.
// Source SHA-256, in image_1, image_2, image_3 order:
// 89bc1a50b46d7f792b64f740c92c9a187ffd13d25e9d585bddb895188f4985a8
// 88639c2ebc3320cf20db53a47529b2e9834a6c2588c8fdc6cb9a8fc086f00db2
// a100c95cad1f4bdebaffea09f5cc683c57722cca5eababb735f88c45f7326930
const dimensions = { width: 1200, height: 896 } as const;
export const illustrations = {
  capsule: { src: capsule, ...dimensions },
  analytics: { src: analytics, ...dimensions },
  portal: { src: portal, ...dimensions },
} as const;
