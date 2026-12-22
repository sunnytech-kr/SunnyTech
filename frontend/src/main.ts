import { registerPwa } from "./app/install";
import { createApp } from "vue";
import { createPinia } from "pinia";
import { RouterView } from "vue-router";
import { createAppRouter } from "./app/router";
import "./shared/styles/base.css";
const pinia = createPinia();
const router = createAppRouter(pinia);
const app = createApp(RouterView);
app.use(pinia).use(router);
app.mount("#app");

if (import.meta.env.PROD) registerPwa();
