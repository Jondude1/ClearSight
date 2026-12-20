import { defineConfig } from 'vite'

// Relative paths, so the same build works inside the .ehpk package and when served by the phone app.
export default defineConfig({ base: './' })
