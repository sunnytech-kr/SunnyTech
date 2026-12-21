import { ref, shallowRef } from "vue";

interface InstallPrompt extends Event {
  prompt(): Promise<void>;
  userChoice: Promise<{ outcome: "accepted" | "dismissed" }>;
}

export const installPrompt = shallowRef<InstallPrompt>();
export const installed = ref(false);

export function registerPwa() {
  if (!window.isSecureContext || !("serviceWorker" in navigator)) return;
  installed.value =
    window.matchMedia("(display-mode: standalone)").matches ||
    (navigator as Navigator & { standalone?: boolean }).standalone === true;
  window.addEventListener("beforeinstallprompt", (event) => {
    event.preventDefault();
    installPrompt.value = event as InstallPrompt;
  });
  window.addEventListener("appinstalled", () => {
    installed.value = true;
    installPrompt.value = undefined;
  });
  void navigator.serviceWorker
    .register("/sw.js", { scope: "/", updateViaCache: "none" })
    .catch(() => {
      console.warn("SunnyTech 서비스 워커를 등록하지 못했습니다.");
    });
}
