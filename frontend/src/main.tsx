import React from "react";
import ReactDOM from "react-dom/client";
import App from "./App";
import { isNativeAndroidApp } from "./engine/nativeBridge";
import "./styles/app.css";

if (
  "serviceWorker" in navigator &&
  import.meta.env.PROD &&
  !isNativeAndroidApp() &&
  window.location.protocol.startsWith("http")
) {
  window.addEventListener("load", () => {
    navigator.serviceWorker.register("./sw.js").catch(() => undefined);
  });
}

ReactDOM.createRoot(document.getElementById("root")!).render(
  <React.StrictMode>
    <App />
  </React.StrictMode>
);
