import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

// Produces the backend's static resources, so `mvn package` ships the SPA in the jar.
export default defineConfig({
  base: '/',
  plugins: [react()],
  server: {
    port: 5173,
    proxy: {
      '/api': 'http://localhost:8090',
      '/login': 'http://localhost:8090',
      '/logout': 'http://localhost:8090',
    },
  },
  build: {
    outDir: '../src/main/resources/static',
    emptyOutDir: true,
  },
});
