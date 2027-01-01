import { createRoot } from "react-dom/client";
import { BrowserRouter } from "react-router";
import { App } from "./app/App";
import { createRuntime } from "./app/runtime";
import "./shared/styles/index.css";
const root = document.getElementById("root");
if (!root) throw Error("Missing root");
createRoot(root).render(
  <BrowserRouter>
    <App runtime={createRuntime()} />
  </BrowserRouter>,
);
