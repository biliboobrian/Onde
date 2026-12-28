import './app.css'
import { mount } from 'svelte'
import App from './App.svelte'
import './lib/install.svelte' // écoute dès le chargement : le navigateur annonce tôt que l'installation est possible

mount(App, { target: document.getElementById('app')! })
if ('serviceWorker' in navigator && import.meta.env.PROD) navigator.serviceWorker.register('/sw.js').catch(() => {})
