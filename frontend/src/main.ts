import { registerPwa } from "./app/install";
import { createApp, h, ref } from "vue";
import { onSessionChange, useSessionStore } from "@/features/auth/session";
import { createPinia } from "pinia";
import { RouterView, START_LOCATION } from "vue-router";
import { createAppRouter } from "./app/router";
import "./shared/styles/base.css";
const pinia = createPinia();
const router = createAppRouter(pinia);
const session = useSessionStore(pinia);
const checking = ref(false);
const revision = ref(0);
const app = createApp(() =>
  checking.value ? null : h(RouterView, { key: revision.value }),
);

onSessionChange(async () => {
  const route = router.currentRoute.value;
  session.clear();
  // The first guard may still be waiting for the session we just invalidated.
  // Until it commits, only history knows the requested path, query and hash.
  if (route === START_LOCATION) {
    await router.replace(router.options.history.location);
    return;
  }
  // Leave public forms alone. Dispose private data before checking access again.
  if (
    !route.meta.access &&
    !["account", "home", "simulation"].includes(String(route.name))
  )
    return;
  const version = ++revision.value;
  if (route.meta.access) {
    checking.value = true;
    try {
      await router.replace({
        path: route.path,
        query: route.query,
        hash: route.hash,
        force: true,
      });
    } finally {
      if (version === revision.value) checking.value = false;
    }
  } else {
    checking.value = false;
  }
});
app.use(pinia).use(router);
app.mount("#app");

if (import.meta.env.PROD) registerPwa();
