/// <reference types="vite/client" />

interface ImportMetaEnv {
  /**
   * Origin of the deployed backend, e.g. `https://flowlab-backend.onrender.com`.
   * Leave unset for same-origin deployments (local Vite proxy / nginx reverse proxy).
   */
  readonly VITE_API_BASE_URL?: string;
}

interface ImportMeta {
  readonly env: ImportMetaEnv;
}
