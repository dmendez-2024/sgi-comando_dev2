import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

export default defineConfig({
  plugins: [react()],
  // CAJ-STD-UI-001 §15.5: destino es2023, sin mapas de fuente y sin recursos en línea (CSP: fuentes e imágenes como archivos).
  build: {
    target: 'es2023',
    sourcemap: false,
    assetsInlineLimit: 0,
  },
  base: process.env.VITE_BASE_PATH || (process.env.NODE_ENV === 'production' ? '/dev.comando/' : '/'),
  server: {
    port: 5173
  }
});
