import { initializeApp } from "https://www.gstatic.com/firebasejs/11.0.2/firebase-app.js";
import {
  getAuth,
  GoogleAuthProvider,
  onAuthStateChanged,
  signInWithPopup,
  signOut
} from "https://www.gstatic.com/firebasejs/11.0.2/firebase-auth.js";
import {
  collection,
  deleteDoc,
  doc,
  getDoc,
  getFirestore,
  onSnapshot,
  serverTimestamp,
  setDoc,
  updateDoc
} from "https://www.gstatic.com/firebasejs/11.0.2/firebase-firestore.js";

// Enlaces configurables del portal de descarga APK
const APK_CONFIG = {
  version: "v1.0.0",
  downloadUrl: "https://github.com/anthi-driver/ANTHI/releases/latest",
  buildsUrl: "https://github.com/anthi-driver/ANTHI/actions"
};

// Administradores autorizados para gestionar activation_codes en ouro-indriver
const ADMIN_EMAILS = ["appcasanare2027@gmail.com"];

const firebaseConfig = {
  apiKey: "AIzaSyBOt6su9_sQXCu-YCdFei77_zlJkSsbho4",
  authDomain: "ouro-indriver.firebaseapp.com",
  projectId: "ouro-indriver",
  storageBucket: "ouro-indriver.firebasestorage.app",
  messagingSenderId: "643395716295",
  appId: "1:643395716295:web:8d314539a8d7f8fdd82ae2"
};

const app = initializeApp(firebaseConfig);
const auth = getAuth(app);
const db = getFirestore(app);
const googleProvider = new GoogleAuthProvider();
googleProvider.setCustomParameters({ prompt: "select_account" });

const COLLECTION_NAME = "activation_codes";

// DOM references
const tabPublic = document.getElementById("tab-public");
const tabAdmin = document.getElementById("tab-admin");
const viewPublic = document.getElementById("view-public");
const viewAdmin = document.getElementById("view-admin");

const apkDownloadBtn = document.getElementById("apk-download-btn");
const apkBuildsLink = document.getElementById("apk-builds-link");
const apkVersionLabel = document.getElementById("apk-version-label");

const verifyForm = document.getElementById("verify-form");
const verifyCodeInput = document.getElementById("verify-code-input");
const verifySubmitBtn = document.getElementById("verify-submit-btn");
const verifyResult = document.getElementById("verify-result");

const adminAuthGate = document.getElementById("admin-auth-gate");
const adminDashboard = document.getElementById("admin-dashboard");
const googleLoginBtn = document.getElementById("google-login-btn");
const googleLogoutBtn = document.getElementById("google-logout-btn");
const adminAuthError = document.getElementById("admin-auth-error");
const adminEmailLabel = document.getElementById("admin-email-label");

const statTotal = document.getElementById("stat-total");
const statActive = document.getElementById("stat-active");
const statInactive = document.getElementById("stat-inactive");

const createCodeForm = document.getElementById("create-code-form");
const newCodeInput = document.getElementById("new-code-input");
const newNoteInput = document.getElementById("new-note-input");
const generateRandomBtn = document.getElementById("generate-random-btn");
const createCodeBtn = document.getElementById("create-code-btn");
const createFeedback = document.getElementById("create-feedback");

const searchCodesInput = document.getElementById("search-codes-input");
const filterPills = document.querySelectorAll(".pill-btn");
const codesListEl = document.getElementById("codes-list");
const toastEl = document.getElementById("toast");

// Runtime state
let currentUser = null;
let unsubscribeCodes = null;
let allCodes = [];
let statusFilter = "ALL";
let searchTerm = "";
let toastTimer = null;

// Initialize configurable download links
apkDownloadBtn.href = APK_CONFIG.downloadUrl;
apkBuildsLink.href = APK_CONFIG.buildsUrl;
apkVersionLabel.textContent = APK_CONFIG.version;

// View switching
function switchView(target) {
  const isPublic = target === "public";
  tabPublic.classList.toggle("active", isPublic);
  tabAdmin.classList.toggle("active", !isPublic);
  viewPublic.classList.toggle("active", isPublic);
  viewAdmin.classList.toggle("active", !isPublic);
}

tabPublic.addEventListener("click", () => switchView("public"));
tabAdmin.addEventListener("click", () => switchView("admin"));

// Helpers
function showToast(message) {
  toastEl.textContent = message;
  toastEl.classList.remove("hidden");
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => toastEl.classList.add("hidden"), 2400);
}

function setBanner(el, type, message) {
  el.className = `status-banner ${type}`;
  el.textContent = message;
  el.classList.remove("hidden");
}

function generateRandomCode() {
  const alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
  const block = () => {
    const bytes = new Uint8Array(4);
    crypto.getRandomValues(bytes);
    return Array.from(bytes, (b) => alphabet[b % alphabet.length]).join("");
  };
  return `RP-${block()}-${block()}`;
}

function isAuthorizedAdmin(user) {
  if (!user || !user.email) return false;
  return ADMIN_EMAILS.some(
    (allowed) => allowed.toLowerCase() === user.email.toLowerCase()
  );
}

function formatTimestamp(ts) {
  if (!ts || typeof ts.toDate !== "function") return "Reciente";
  return ts.toDate().toLocaleString("es-CO", {
    dateStyle: "short",
    timeStyle: "short"
  });
}

// Public single-document verification (never lists collection)
verifyForm.addEventListener("submit", async (e) => {
  e.preventDefault();
  const code = verifyCodeInput.value.trim().toUpperCase();
  verifyCodeInput.value = code;
  if (!code) return;

  verifySubmitBtn.disabled = true;
  verifyResult.classList.add("hidden");

  try {
    const snap = await getDoc(doc(db, COLLECTION_NAME, code));
    if (!snap.exists()) {
      setBanner(
        verifyResult,
        "error",
        `El código ${code} no existe en ouro-indriver.`
      );
      return;
    }

    const data = snap.data();
    const status = String(data?.status || "").trim().toUpperCase();
    if (status === "ACTIVE") {
      setBanner(
        verifyResult,
        "success",
        `Licencia ${code} ACTIVA. Puedes ingresarla directamente en la app Anti Driver.`
      );
    } else {
      setBanner(
        verifyResult,
        "warning",
        `El código ${code} se encuentra en estado ${status || "INACTIVE"}.`
      );
    }
  } catch (err) {
    setBanner(
      verifyResult,
      "error",
      `No se pudo verificar el código: ${err.message}`
    );
  } finally {
    verifySubmitBtn.disabled = false;
  }
});

// Admin Google Auth
googleLoginBtn.addEventListener("click", async () => {
  adminAuthError.classList.add("hidden");
  googleLoginBtn.disabled = true;
  try {
    await signInWithPopup(auth, googleProvider);
  } catch (err) {
    setBanner(adminAuthError, "error", `Error al iniciar sesión: ${err.message}`);
  } finally {
    googleLoginBtn.disabled = false;
  }
});

googleLogoutBtn.addEventListener("click", async () => {
  await signOut(auth);
});

onAuthStateChanged(auth, async (user) => {
  if (unsubscribeCodes) {
    unsubscribeCodes();
    unsubscribeCodes = null;
  }

  if (!user) {
    currentUser = null;
    adminAuthGate.classList.remove("hidden");
    adminDashboard.classList.add("hidden");
    return;
  }

  if (!isAuthorizedAdmin(user)) {
    const rejectedEmail = user.email || "Cuenta no autorizada";
    await signOut(auth);
    adminAuthGate.classList.remove("hidden");
    adminDashboard.classList.add("hidden");
    setBanner(
      adminAuthError,
      "error",
      `Acceso denegado para ${rejectedEmail}. Inicia sesión con la cuenta de administrador.`
    );
    return;
  }

  currentUser = user;
  adminEmailLabel.textContent = user.email;
  adminAuthError.classList.add("hidden");
  adminAuthGate.classList.add("hidden");
  adminDashboard.classList.remove("hidden");
  subscribeCodesRealtime();
});

// Realtime listener on activation_codes
function subscribeCodesRealtime() {
  unsubscribeCodes = onSnapshot(
    collection(db, COLLECTION_NAME),
    (snapshot) => {
      allCodes = snapshot.docs
        .map((docSnap) => {
          const data = docSnap.data();
          return {
            id: docSnap.id,
            code: String(data.code || docSnap.id).toUpperCase(),
            status: String(data.status || "INACTIVE").toUpperCase(),
            note: String(data.note || ""),
            createdAt: data.createdAt || null,
            updatedAt: data.updatedAt || null
          };
        })
        .sort((a, b) => {
          const tA = a.updatedAt?.toMillis?.() || a.createdAt?.toMillis?.() || 0;
          const tB = b.updatedAt?.toMillis?.() || b.createdAt?.toMillis?.() || 0;
          return tB - tA;
        });

      renderStats();
      renderCodesList();
    },
    (err) => {
      codesListEl.innerHTML = `<p class="empty-state">Error leyendo Firestore: ${err.message}</p>`;
    }
  );
}

function renderStats() {
  const activeCount = allCodes.filter((c) => c.status === "ACTIVE").length;
  const inactiveCount = allCodes.length - activeCount;
  statTotal.textContent = String(allCodes.length);
  statActive.textContent = String(activeCount);
  statInactive.textContent = String(inactiveCount);
}

function renderCodesList() {
  const q = searchTerm.trim().toLowerCase();
  const filtered = allCodes.filter((item) => {
    const matchesStatus = statusFilter === "ALL" || item.status === statusFilter;
    const matchesSearch =
      !q ||
      item.code.toLowerCase().includes(q) ||
      item.note.toLowerCase().includes(q);
    return matchesStatus && matchesSearch;
  });

  codesListEl.innerHTML = "";

  if (filtered.length === 0) {
    const empty = document.createElement("p");
    empty.className = "empty-state";
    empty.textContent =
      allCodes.length === 0
        ? "Aún no hay códigos registrados en activation_codes."
        : "No hay códigos que coincidan con el filtro actual.";
    codesListEl.appendChild(empty);
    return;
  }

  for (const item of filtered) {
    const row = document.createElement("article");
    row.className = "code-row";

    const main = document.createElement("div");
    main.className = "code-main";

    const top = document.createElement("div");
    top.className = "code-top";

    const codeEl = document.createElement("span");
    codeEl.className = "code-value mono";
    codeEl.textContent = item.code;

    const badge = document.createElement("span");
    const isActive = item.status === "ACTIVE";
    badge.className = `badge ${isActive ? "badge-active" : "badge-inactive"}`;
    badge.textContent = item.status;

    top.append(codeEl, badge);

    const meta = document.createElement("div");
    meta.className = "code-meta";
    const noteText = item.note ? item.note : "Sin nota";
    meta.textContent = `${noteText} · Actualizado: ${formatTimestamp(item.updatedAt || item.createdAt)}`;

    main.append(top, meta);

    const actions = document.createElement("div");
    actions.className = "code-actions";

    const copyBtn = document.createElement("button");
    copyBtn.type = "button";
    copyBtn.className = "btn btn-ghost btn-sm";
    copyBtn.textContent = "Copiar";
    copyBtn.addEventListener("click", async () => {
      try {
        await navigator.clipboard.writeText(item.code);
        showToast(`Copiado: ${item.code}`);
      } catch {
        showToast("No se pudo copiar al portapapeles");
      }
    });

    const toggleBtn = document.createElement("button");
    toggleBtn.type = "button";
    toggleBtn.className = `btn btn-sm ${isActive ? "btn-amber" : "btn-emerald"}`;
    toggleBtn.textContent = isActive ? "Pausar" : "Activar";
    toggleBtn.addEventListener("click", async () => {
      toggleBtn.disabled = true;
      const nextStatus = isActive ? "INACTIVE" : "ACTIVE";
      try {
        await updateDoc(doc(db, COLLECTION_NAME, item.id), {
          status: nextStatus,
          updatedAt: serverTimestamp()
        });
        showToast(`${item.code} → ${nextStatus}`);
      } catch (err) {
        showToast(`Error: ${err.message}`);
        toggleBtn.disabled = false;
      }
    });

    const deleteBtn = document.createElement("button");
    deleteBtn.type = "button";
    deleteBtn.className = "btn btn-danger btn-sm";
    deleteBtn.textContent = "Eliminar";
    deleteBtn.addEventListener("click", async () => {
      if (deleteBtn.dataset.confirm !== "true") {
        deleteBtn.dataset.confirm = "true";
        deleteBtn.textContent = "¿Confirmar?";
        setTimeout(() => {
          if (deleteBtn.isConnected) {
            deleteBtn.dataset.confirm = "";
            deleteBtn.textContent = "Eliminar";
          }
        }, 3000);
        return;
      }
      deleteBtn.disabled = true;
      try {
        await deleteDoc(doc(db, COLLECTION_NAME, item.id));
        showToast(`Eliminado: ${item.code}`);
      } catch (err) {
        showToast(`Error: ${err.message}`);
        deleteBtn.disabled = false;
      }
    });

    actions.append(copyBtn, toggleBtn, deleteBtn);
    row.append(main, actions);
    codesListEl.appendChild(row);
  }
}

// Generator actions
generateRandomBtn.addEventListener("click", () => {
  newCodeInput.value = generateRandomCode();
  createFeedback.classList.add("hidden");
});

createCodeForm.addEventListener("submit", async (e) => {
  e.preventDefault();
  if (!currentUser) return;

  const code = newCodeInput.value.trim().toUpperCase().replace(/\s+/g, "-");
  const note = newNoteInput.value.trim();
  newCodeInput.value = code;

  if (!code || code.includes("/")) {
    setBanner(createFeedback, "error", "Ingresa un código válido (sin '/').");
    return;
  }

  createCodeBtn.disabled = true;
  createFeedback.classList.add("hidden");

  try {
    const ref = doc(db, COLLECTION_NAME, code);
    const existing = await getDoc(ref);
    if (existing.exists()) {
      setBanner(
        createFeedback,
        "warning",
        `El código ${code} ya existe. Usa la lista inferior para activarlo o pausarlo.`
      );
      return;
    }

    await setDoc(ref, {
      code,
      status: "ACTIVE",
      note,
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp(),
      createdByUid: currentUser.uid
    });

    newCodeInput.value = "";
    newNoteInput.value = "";
    setBanner(createFeedback, "success", `Código ${code} creado y activado.`);
    showToast(`Código ${code} creado`);
  } catch (err) {
    setBanner(createFeedback, "error", `No se pudo guardar: ${err.message}`);
  } finally {
    createCodeBtn.disabled = false;
  }
});

// Search & status filters
searchCodesInput.addEventListener("input", () => {
  searchTerm = searchCodesInput.value;
  renderCodesList();
});

filterPills.forEach((btn) => {
  btn.addEventListener("click", () => {
    statusFilter = btn.dataset.filter || "ALL";
    filterPills.forEach((b) => b.classList.toggle("active", b === btn));
    renderCodesList();
  });
});

// Pre-fill initial random suggestion
newCodeInput.value = generateRandomCode();
