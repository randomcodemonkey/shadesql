// Baked by the image build (build.sh -> Dockerfile); "dev" outside it.
export const version = import.meta.env.VITE_APP_VERSION ?? 'dev';
export const commit = import.meta.env.VITE_APP_COMMIT ?? 'dev';
