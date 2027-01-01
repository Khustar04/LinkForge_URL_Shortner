type IllustrationProps = {
  src: string;
  width: number;
  height: number;
  loading?: "eager" | "lazy";
} & ({ decorative: true; alt?: never } | { decorative?: false; alt: string });

export function Illustration(props: IllustrationProps) {
  const { src, width, height, loading = "lazy" } = props;
  // Accept local public paths and Vite asset paths only.
  if (!/^\/(?!\/)[A-Za-z0-9_./-]+$/.test(src) || src.includes(".."))
    throw Error("Expected a local illustration path");
  if (![width, height].every((n) => Number.isSafeInteger(n) && n > 0))
    throw Error("Invalid illustration size");
  const alt = props.decorative ? "" : props.alt.trim();
  if (!props.decorative && !alt)
    throw Error("Informative illustrations require a description");
  return (
    <img
      src={src}
      alt={alt}
      width={width}
      height={height}
      loading={loading}
      decoding="async"
      className="block h-auto max-w-full rounded-lg object-contain"
    />
  );
}
