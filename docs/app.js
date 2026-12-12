import { initializeApp } from "https://www.gstatic.com/firebasejs/11.0.2/firebase-app.js";
import {
  browserLocalPersistence,
  browserSessionPersistence,
  getAuth,
  getRedirectResult,
  GoogleAuthProvider,
  inMemoryPersistence,
  onAuthStateChanged,
  setPersistence,
  signInWithPopup,
  signInWithRedirect,
  signOut
} from "https://www.gstatic.com/firebasejs/11.0.2/firebase-auth.js";
import {
  Timestamp,
  collection,
  deleteDoc,
  doc,
  documentId,
  getCountFromServer,
  getDoc,
  getDocs,
  getFirestore,
  limit,
  orderBy,
  query,
  serverTimestamp,
  setDoc,
  startAfter,
  updateDoc,
  where,
  writeBatch
} from "https://www.gstatic.com/firebasejs/11.0.2/firebase-firestore.js";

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
const PAGE_SIZE = 50;
const DAY_MS = 24 * 60 * 60 * 1000;
const EXPIRING_WINDOW_MS = 2 * DAY_MS;

// DOM references
const tabPublic = document.getElementById("tab-public");
const tabAdmin = document.getElementById("tab-admin");
const viewPublic = document.getElementById("view-public");
const viewAdmin = document.getElementById("view-admin");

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
const adminApkDownloadBtn = document.getElementById("admin-apk-download-btn");
const adminApkCopyBtn = document.getElementById("admin-apk-copy-btn");

const statTotal = document.getElementById("stat-total");
const statActive = document.getElementById("stat-active");
const statExpiring = document.getElementById("stat-expiring");
const statExpired = document.getElementById("stat-expired");

const createCodeForm = document.getElementById("create-code-form");
const newCodeInput = document.getElementById("new-code-input");
const newNoteInput = document.getElementById("new-note-input");
const newDaysSelect = document.getElementById("new-days-select");
const newCustomDaysInput = document.getElementById("new-custom-days");
const generateRandomBtn = document.getElementById("generate-random-btn");
const createCodeBtn = document.getElementById("create-code-btn");
const createFeedback = document.getElementById("create-feedback");

const bulkPasteInput = document.getElementById("bulk-paste-input");
const bulkMatchBtn = document.getElementById("bulk-match-btn");
const selectPageBtn = document.getElementById("select-page-btn");
const clearSelectionBtn = document.getElementById("clear-selection-btn");
const bulkPasteFeedback = document.getElementById("bulk-paste-feedback");
const selectedCountBadge = document.getElementById("selected-count-badge");
const pillSelectedCount = document.getElementById("pill-selected-count");
const bulkRenewDaysSelect = document.getElementById("bulk-renew-days");
const bulkRenewBtn = document.getElementById("bulk-renew-btn");

const searchCodesInput = document.getElementById("search-codes-input");
const refreshListBtn = document.getElementById("refresh-list-btn");
const filterPills = document.querySelectorAll(".pill-btn");
const codesListEl = document.getElementById("codes-list");
const paginationInfoEl = document.getElementById("pagination-info");
const pagePrevBtn = document.getElementById("page-prev-btn");
const pageNextBtn = document.getElementById("page-next-btn");
const toastEl = document.getElementById("toast");

// Runtime state
let currentUser = null;
let statusFilter = "ALL";
let searchTerm = "";
let pageIndex = 0;
let pageCursors = [null]; // DocumentSnapshot cursor before each page
let hasNextPage = false;
let currentPageItems = [];
const selectedRecords = new Map(); // codeId -> normalized item
let toastTimer = null;
let searchDebounceTimer = null;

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
  toastTimer = setTimeout(() => toastEl.classList.add("hidden"), 2500);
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

function parseMillis(value) {
  if (!value) return null;
  if (typeof value.toMillis === "function") return value.toMillis();
  if (typeof value === "object" && typeof value.seconds === "number") {
    return value.seconds * 1000;
  }
  if (typeof value === "number" && Number.isFinite(value)) return value;
  if (typeof value === "string") {
    const parsed = Date.parse(value);
    return Number.isFinite(parsed) ? parsed : null;
  }
  return null;
}

function formatDateTime(ms) {
  if (!ms) return "Sin fecha";
  return new Date(ms).toLocaleString("es-CO", {
    dateStyle: "short",
    timeStyle: "short"
  });
}

function getPositiveDays(selectEl, fallback = 30) {
  const parsed = Number.parseInt(selectEl?.value || String(fallback), 10);
  return Number.isFinite(parsed) && parsed >= 1 ? parsed : fallback;
}

function getCreateDurationDays() {
  const raw = Number.parseInt(newCustomDaysInput?.value || "", 10);
  if (!Number.isFinite(raw) || raw < 1 || raw > 3650) return null;
  return raw;
}

function formatRemainingTime(diffMs) {
  const totalHours = Math.max(1, Math.floor(diffMs / (60 * 60 * 1000)));
  const days = Math.floor(totalHours / 24);
  const hours = totalHours % 24;
  if (days > 0 && hours > 0) return `${days}d ${hours}h`;
  if (days > 0) return `${days}d`;
  return `${Math.max(1, totalHours)}h`;
}

function computeNextExpiresDate(currentExpiresMs, daysToAdd) {
  const now = Date.now();
  const baseMs = currentExpiresMs && currentExpiresMs > now ? currentExpiresMs : now;
  return new Date(baseMs + daysToAdd * DAY_MS);
}

function normalizeDoc(docSnap) {
  const data = docSnap.data() || {};
  const rawDuration = Number(data.durationDays);
  return {
    id: docSnap.id,
    code: String(data.code || docSnap.id).toUpperCase(),
    status: String(data.status || "INACTIVE").toUpperCase(),
    note: String(data.note || ""),
    durationDays: Number.isFinite(rawDuration) && rawDuration > 0 ? rawDuration : null,
    expiresAtMs: parseMillis(data.expiresAt),
    createdAtMs: parseMillis(data.createdAt),
    updatedAtMs: parseMillis(data.updatedAt)
  };
}

function getExpiryMeta(expiresAtMs) {
  const now = Date.now();
  if (!expiresAtMs) {
    return {
      state: "missing",
      label: "Sin expiresAt · asignar vigencia",
      className: "expired"
    };
  }
  const diffMs = expiresAtMs - now;
  const dateStr = formatDateTime(expiresAtMs);
  if (diffMs <= 0) {
    const agoText = formatRemainingTime(Math.abs(diffMs));
    return {
      state: "expired",
      label: `Vencido el ${dateStr} (hace ${agoText})`,
      className: "expired"
    };
  }
  const leftText = formatRemainingTime(diffMs);
  if (diffMs <= EXPIRING_WINDOW_MS) {
    return {
      state: "expiring",
      label: `Por vencer (<= 2 días): ${dateStr} (restan ${leftText})`,
      className: "expiring"
    };
  }
  return {
    state: "ok",
    label: `Vence: ${dateStr} (restan ${leftText})`,
    className: ""
  };
}

function updateSelectionUi() {
  const count = selectedRecords.size;
  const days = getPositiveDays(bulkRenewDaysSelect, 30);
  selectedCountBadge.textContent = `${count} seleccionado${count === 1 ? "" : "s"}`;
  pillSelectedCount.textContent = String(count);
  bulkRenewBtn.disabled = count === 0;
  bulkRenewBtn.textContent =
    count > 0
      ? `Renovar ${count} (+${days} días)`
      : `Renovar seleccionados (+${days} días)`;
}

bulkRenewDaysSelect.addEventListener("change", () => {
  updateSelectionUi();
  renderCodesList();
});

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

    const item = normalizeDoc(snap);
    const isExpired = item.expiresAtMs !== null && item.expiresAtMs <= Date.now();
    if (item.status === "ACTIVE" && !isExpired) {
      const expText = item.expiresAtMs ? ` Vigencia hasta ${formatDateTime(item.expiresAtMs)}.` : "";
      setBanner(
        verifyResult,
        "success",
        `Licencia ${code} ACTIVA.${expText} Puedes ingresarla en Anti Driver.`
      );
    } else if (isExpired) {
      setBanner(
        verifyResult,
        "warning",
        `La licencia ${code} venció el ${formatDateTime(item.expiresAtMs)}. Solicita renovación.`
      );
    } else {
      setBanner(
        verifyResult,
        "warning",
        `El código ${code} se encuentra en estado ${item.status || "INACTIVE"}.`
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

let resolvedAdminApkUrl = null;

async function ensurePortableAuthSession() {
  for (const mode of [browserLocalPersistence, browserSessionPersistence, inMemoryPersistence]) {
    try {
      await setPersistence(auth, mode);
      break;
    } catch {
      // Fallback for mobile/private browsers
    }
  }
  try {
    await getRedirectResult(auth);
  } catch (err) {
    setBanner(adminAuthError, "error", `Error al completar acceso: ${err.message}`);
  }
}
ensurePortableAuthSession();

async function resolveAdminApkUrl() {
  if (!currentUser) return "#";
  if (resolvedAdminApkUrl) return resolvedAdminApkUrl;
  const fallbackUrl = "https://github.com/ANTHI-DRIVER/ANTHI/releases/latest/download/ouro-indriver.apk";
  const apiBase = "https://api.github.com/repos/ANTHI-DRIVER/ANTHI/releases";
  const pickApk = (rel) => {
    const assets = Array.isArray(rel?.assets) ? rel.assets : [];
    const apks = assets
      .filter((a) => typeof a?.name === "string" && a.name.toLowerCase().endsWith(".apk") && a?.browser_download_url)
      .sort((a, b) => Date.parse(b.updated_at || 0) - Date.parse(a.updated_at || 0));
    return apks[0]?.browser_download_url || null;
  };
  try {
    const latestRes = await fetch(`${apiBase}/latest`, {
      headers: { Accept: "application/vnd.github+json" },
      cache: "no-store"
    });
    if (latestRes.ok) {
      const apk = pickApk(await latestRes.json());
      if (apk) {
        resolvedAdminApkUrl = apk;
        return apk;
      }
    }
    const listRes = await fetch(`${apiBase}?per_page=5`, {
      headers: { Accept: "application/vnd.github+json" },
      cache: "no-store"
    });
    if (listRes.ok) {
      const list = await listRes.json();
      if (Array.isArray(list)) {
        for (const rel of list) {
          const apk = pickApk(rel);
          if (apk) {
            resolvedAdminApkUrl = apk;
            return apk;
          }
        }
      }
    }
  } catch {
    // Fallback to latest asset URL
  }
  return fallbackUrl;
}

if (adminApkDownloadBtn) {
  adminApkDownloadBtn.addEventListener("click", async (e) => {
    if (!currentUser) {
      e.preventDefault();
      return;
    }
    if (resolvedAdminApkUrl) return;
    e.preventDefault();
    const url = await resolveAdminApkUrl();
    adminApkDownloadBtn.href = url;
    window.location.assign(url);
  });
}

if (adminApkCopyBtn) {
  adminApkCopyBtn.addEventListener("click", async () => {
    if (!currentUser) return;
    const url = await resolveAdminApkUrl();
    try {
      await navigator.clipboard.writeText(url);
      showToast("Enlace APK copiado");
    } catch {
      showToast("No se pudo copiar al portapapeles");
    }
  });
}

// Admin Google Auth (compatible con otro celular o navegador)
googleLoginBtn.addEventListener("click", async () => {
  adminAuthError.classList.add("hidden");
  googleLoginBtn.disabled = true;
  try {
    await signInWithPopup(auth, googleProvider);
  } catch (err) {
    const code = err?.code || "";
    const shouldFallbackToRedirect =
      code === "auth/popup-blocked" ||
      code === "auth/popup-closed-by-user" ||
      code === "auth/cancelled-popup-request" ||
      code === "auth/operation-not-supported-in-this-environment" ||
      code === "auth/web-storage-unsupported";
    if (shouldFallbackToRedirect) {
      await signInWithRedirect(auth, googleProvider);
      return;
    }
    setBanner(adminAuthError, "error", `Error al iniciar sesión: ${err.message}`);
  } finally {
    googleLoginBtn.disabled = false;
  }
});

googleLogoutBtn.addEventListener("click", async () => {
  await signOut(auth);
});

onAuthStateChanged(auth, async (user) => {
  if (!user) {
    currentUser = null;
    resolvedAdminApkUrl = null;
    if (adminApkDownloadBtn) adminApkDownloadBtn.href = "#";
    adminAuthGate.classList.remove("hidden");
    adminDashboard.classList.add("hidden");
    return;
  }

  if (!isAuthorizedAdmin(user)) {
    const rejectedEmail = user.email || "Cuenta no autorizada";
    currentUser = null;
    resolvedAdminApkUrl = null;
    if (adminApkDownloadBtn) adminApkDownloadBtn.href = "#";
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
  resolveAdminApkUrl().then((url) => {
    if (currentUser && adminApkDownloadBtn) adminApkDownloadBtn.href = url;
  });
  updateSelectionUi();
  await Promise.all([refreshServerCounts(), resetAndLoadPage()]);
});

// Server-side aggregation counts (scales to thousands of docs with minimal reads)
async function refreshServerCounts() {
  const colRef = collection(db, COLLECTION_NAME);
  const nowTs = Timestamp.fromMillis(Date.now());
  const plus2DaysTs = Timestamp.fromMillis(Date.now() + EXPIRING_WINDOW_MS);

  const results = await Promise.allSettled([
    getCountFromServer(colRef),
    getCountFromServer(query(colRef, where("status", "==", "ACTIVE"))),
    getCountFromServer(
      query(colRef, where("expiresAt", ">", nowTs), where("expiresAt", "<=", plus2DaysTs))
    ),
    getCountFromServer(query(colRef, where("expiresAt", "<=", nowTs)))
  ]);

  const readCount = (res) =>
    res.status === "fulfilled" ? String(res.value.data().count) : "—";

  statTotal.textContent = readCount(results[0]);
  statActive.textContent = readCount(results[1]);
  statExpiring.textContent = readCount(results[2]);
  statExpired.textContent = readCount(results[3]);
}

async function resetAndLoadPage() {
  pageIndex = 0;
  pageCursors = [null];
  await loadCurrentPage();
}

async function loadCurrentPage() {
  if (!currentUser) return;

  codesListEl.innerHTML = `<p class="empty-state">Cargando códigos desde Firestore...</p>`;
  pagePrevBtn.disabled = true;
  pageNextBtn.disabled = true;

  const trimmedSearch = searchTerm.trim();

  // Client-side paginated view of selected items
  if (statusFilter === "SELECTED") {
    const qLower = trimmedSearch.toLowerCase();
    const allSelected = Array.from(selectedRecords.values()).filter((item) => {
      if (!qLower) return true;
      return (
        item.code.toLowerCase().includes(qLower) ||
        item.note.toLowerCase().includes(qLower)
      );
    });
    const start = pageIndex * PAGE_SIZE;
    currentPageItems = allSelected.slice(start, start + PAGE_SIZE);
    hasNextPage = start + PAGE_SIZE < allSelected.length;
    renderCodesList();
    updatePaginationUi(allSelected.length);
    return;
  }

  try {
    const colRef = collection(db, COLLECTION_NAME);

    // Fast exact/prefix lookup across thousands of codes using __name__ index
    if (trimmedSearch.length > 0) {
      const upper = trimmedSearch.toUpperCase();
      const lower = trimmedSearch.toLowerCase();
      const [exactRes, prefixRes] = await Promise.allSettled([
        !upper.includes("/") ? getDoc(doc(db, COLLECTION_NAME, upper)) : Promise.resolve(null),
        getDocs(
          query(
            colRef,
            where(documentId(), ">=", upper),
            where(documentId(), "<=", `${upper}\uf8ff`),
            limit(PAGE_SIZE)
          )
        )
      ]);

      const merged = new Map();
      if (exactRes.status === "fulfilled" && exactRes.value?.exists?.()) {
        const item = normalizeDoc(exactRes.value);
        merged.set(item.id, item);
      }
      if (prefixRes.status === "fulfilled") {
        prefixRes.value.docs.forEach((d) => {
          const item = normalizeDoc(d);
          merged.set(item.id, item);
        });
      }

      // If no ID match, scan first batch by note match as fallback
      if (merged.size === 0) {
        const fallbackSnap = await getDocs(query(colRef, orderBy(documentId()), limit(200)));
        fallbackSnap.docs.forEach((d) => {
          const item = normalizeDoc(d);
          if (
            item.code.toLowerCase().includes(lower) ||
            item.note.toLowerCase().includes(lower)
          ) {
            merged.set(item.id, item);
          }
        });
      }

      const now = Date.now();
      currentPageItems = Array.from(merged.values()).filter((item) => {
        if (statusFilter === "ACTIVE") return item.status === "ACTIVE";
        if (statusFilter === "INACTIVE") return item.status !== "ACTIVE";
        if (statusFilter === "EXPIRED") {
          return item.expiresAtMs !== null && item.expiresAtMs <= now;
        }
        if (statusFilter === "EXPIRING_SOON") {
          return (
            item.expiresAtMs !== null &&
            item.expiresAtMs > now &&
            item.expiresAtMs <= now + EXPIRING_WINDOW_MS
          );
        }
        return true;
      });
      hasNextPage = false;
      renderCodesList();
      updatePaginationUi();
      return;
    }

    // Index-free single-field paginated queries
    const cursor = pageCursors[pageIndex] || null;
    const nowTs = Timestamp.fromMillis(Date.now());
    const plus2DaysTs = Timestamp.fromMillis(Date.now() + EXPIRING_WINDOW_MS);
    const constraints = [];

    if (statusFilter === "EXPIRED") {
      constraints.push(where("expiresAt", "<=", nowTs), orderBy("expiresAt", "asc"));
    } else if (statusFilter === "EXPIRING_SOON") {
      constraints.push(
        where("expiresAt", ">", nowTs),
        where("expiresAt", "<=", plus2DaysTs),
        orderBy("expiresAt", "asc")
      );
    } else if (statusFilter === "ACTIVE") {
      constraints.push(where("status", "==", "ACTIVE"));
    } else if (statusFilter === "INACTIVE") {
      constraints.push(where("status", "==", "INACTIVE"));
    } else {
      constraints.push(orderBy(documentId()));
    }

    if (cursor) {
      constraints.push(startAfter(cursor));
    }
    constraints.push(limit(PAGE_SIZE + 1));

    const snap = await getDocs(query(colRef, ...constraints));
    const docs = snap.docs;
    hasNextPage = docs.length > PAGE_SIZE;
    const pageDocs = hasNextPage ? docs.slice(0, PAGE_SIZE) : docs;

    if (hasNextPage && pageDocs.length > 0) {
      pageCursors[pageIndex + 1] = pageDocs[pageDocs.length - 1];
    }

    currentPageItems = pageDocs.map((d) => {
      const item = normalizeDoc(d);
      if (selectedRecords.has(item.id)) {
        selectedRecords.set(item.id, item);
      }
      return item;
    });

    renderCodesList();
    updatePaginationUi();
  } catch (err) {
    codesListEl.innerHTML = `<p class="empty-state">Error leyendo Firestore: ${err.message}</p>`;
    updatePaginationUi();
  }
}

function updatePaginationUi(totalSelectedMatches = null) {
  pagePrevBtn.disabled = pageIndex === 0;
  pageNextBtn.disabled = !hasNextPage;
  const suffix =
    totalSelectedMatches !== null ? ` de ${totalSelectedMatches} marcados` : "";
  paginationInfoEl.textContent = `Página ${pageIndex + 1} · ${currentPageItems.length} mostrado(s)${suffix}`;
}

pagePrevBtn.addEventListener("click", async () => {
  if (pageIndex === 0) return;
  pageIndex -= 1;
  await loadCurrentPage();
});

pageNextBtn.addEventListener("click", async () => {
  if (!hasNextPage) return;
  pageIndex += 1;
  await loadCurrentPage();
});

refreshListBtn.addEventListener("click", async () => {
  await Promise.all([refreshServerCounts(), loadCurrentPage()]);
  showToast("Lista actualizada");
});

function renderCodesList() {
  codesListEl.innerHTML = "";
  const renewDays = getPositiveDays(bulkRenewDaysSelect, 30);

  if (currentPageItems.length === 0) {
    const empty = document.createElement("p");
    empty.className = "empty-state";
    empty.textContent =
      statusFilter === "SELECTED"
        ? "No tienes códigos seleccionados. Usa los checkboxes o pega códigos pagados arriba."
        : "No hay códigos que coincidan con el filtro o búsqueda actual.";
    codesListEl.appendChild(empty);
    return;
  }

  for (const item of currentPageItems) {
    const isActive = item.status === "ACTIVE";
    const isSelected = selectedRecords.has(item.id);
    const expiry = getExpiryMeta(item.expiresAtMs);

    const row = document.createElement("article");
    row.className = `code-row${isSelected ? " selected" : ""}`;

    const selectWrap = document.createElement("div");
    selectWrap.className = "code-select-wrap";

    const checkbox = document.createElement("input");
    checkbox.type = "checkbox";
    checkbox.className = "code-checkbox";
    checkbox.checked = isSelected;
    checkbox.setAttribute("aria-label", `Seleccionar ${item.code}`);
    checkbox.addEventListener("change", () => {
      if (checkbox.checked) {
        selectedRecords.set(item.id, item);
      } else {
        selectedRecords.delete(item.id);
      }
      row.classList.toggle("selected", checkbox.checked);
      updateSelectionUi();
      if (statusFilter === "SELECTED" && !checkbox.checked) {
        loadCurrentPage();
      }
    });

    const main = document.createElement("div");
    main.className = "code-main";

    const top = document.createElement("div");
    top.className = "code-top";

    const codeEl = document.createElement("span");
    codeEl.className = "code-value mono";
    codeEl.textContent = item.code;

    const statusBadge = document.createElement("span");
    if (expiry.state === "expired" || expiry.state === "missing") {
      statusBadge.className = "badge badge-expired";
      statusBadge.textContent = expiry.state === "missing" ? "SIN EXPIRACIÓN" : "VENCIDO";
    } else if (!isActive) {
      statusBadge.className = "badge badge-inactive";
      statusBadge.textContent = "INACTIVE";
    } else if (expiry.state === "expiring") {
      statusBadge.className = "badge badge-inactive";
      statusBadge.textContent = "POR VENCER (≤2d)";
    } else {
      statusBadge.className = "badge badge-active";
      statusBadge.textContent = "ACTIVO";
    }
    top.append(codeEl, statusBadge);

    const expiryLine = document.createElement("div");
    expiryLine.className = `code-expiry mono ${expiry.className}`;
    expiryLine.textContent = expiry.label;

    const meta = document.createElement("div");
    meta.className = "code-meta";
    const noteText = item.note ? item.note : "Sin nota";
    const planText = item.durationDays ? ` · Plan ${item.durationDays}d` : "";
    meta.textContent = `${noteText}${planText} · Actualizado: ${formatDateTime(item.updatedAtMs || item.createdAtMs)}`;

    main.append(top, expiryLine, meta);
    selectWrap.append(checkbox, main);

    const actions = document.createElement("div");
    actions.className = "code-actions";

    const renewBtn = document.createElement("button");
    renewBtn.type = "button";
    renewBtn.className = "btn btn-emerald btn-sm";
    renewBtn.textContent = `Renovar +${renewDays}d`;
    renewBtn.addEventListener("click", async () => {
      renewBtn.disabled = true;
      const nextExpDate = computeNextExpiresDate(item.expiresAtMs, renewDays);
      try {
        await updateDoc(doc(db, COLLECTION_NAME, item.id), {
          status: "ACTIVE",
          durationDays: renewDays,
          expiresAt: Timestamp.fromDate(nextExpDate),
          updatedAt: serverTimestamp(),
          renewedAt: serverTimestamp()
        });
        item.status = "ACTIVE";
        item.durationDays = renewDays;
        item.expiresAtMs = nextExpDate.getTime();
        item.updatedAtMs = Date.now();
        if (selectedRecords.has(item.id)) {
          selectedRecords.set(item.id, item);
        }
        showToast(`${item.code} renovado +${renewDays}d`);
        renderCodesList();
        refreshServerCounts();
      } catch (err) {
        showToast(`Error: ${err.message}`);
        renewBtn.disabled = false;
      }
    });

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
    toggleBtn.className = `btn btn-sm ${isActive ? "btn-amber" : "btn-ghost"}`;
    toggleBtn.textContent = isActive ? "Pausar" : "Activar";
    toggleBtn.addEventListener("click", async () => {
      toggleBtn.disabled = true;
      const nextStatus = isActive ? "INACTIVE" : "ACTIVE";
      const payload = {
        status: nextStatus,
        updatedAt: serverTimestamp()
      };
      // Ensure no ACTIVE code is left without a valid future expiresAt
      let nextExpMs = item.expiresAtMs;
      if (nextStatus === "ACTIVE" && (!nextExpMs || nextExpMs <= Date.now())) {
        const nextExpDate = computeNextExpiresDate(null, renewDays);
        nextExpMs = nextExpDate.getTime();
        payload.expiresAt = Timestamp.fromDate(nextExpDate);
        payload.durationDays = renewDays;
      }
      try {
        await updateDoc(doc(db, COLLECTION_NAME, item.id), payload);
        item.status = nextStatus;
        item.expiresAtMs = nextExpMs;
        if (payload.durationDays) item.durationDays = payload.durationDays;
        item.updatedAtMs = Date.now();
        showToast(`${item.code} → ${nextStatus}`);
        renderCodesList();
        refreshServerCounts();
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
        selectedRecords.delete(item.id);
        updateSelectionUi();
        showToast(`Eliminado: ${item.code}`);
        await Promise.all([refreshServerCounts(), loadCurrentPage()]);
      } catch (err) {
        showToast(`Error: ${err.message}`);
        deleteBtn.disabled = false;
      }
    });

    actions.append(renewBtn, copyBtn, toggleBtn, deleteBtn);
    row.append(selectWrap, actions);
    codesListEl.appendChild(row);
  }
}

// Fast paste & match paid codes (works across thousands of docs via parallel getDoc)
bulkMatchBtn.addEventListener("click", async () => {
  if (!currentUser) return;
  const raw = bulkPasteInput.value.trim();
  if (!raw) {
    setBanner(bulkPasteFeedback, "warning", "Pega al menos un código separado por coma, espacio o salto de línea.");
    return;
  }

  const tokens = Array.from(
    new Set(
      raw
        .split(/[\s,;]+/)
        .map((t) => t.trim().toUpperCase())
        .filter((t) => t.length > 0 && !t.includes("/"))
    )
  );

  if (tokens.length === 0) {
    setBanner(bulkPasteFeedback, "error", "No se detectaron códigos válidos.");
    return;
  }

  bulkMatchBtn.disabled = true;
  bulkPasteFeedback.classList.add("hidden");

  try {
    const pageById = new Map(currentPageItems.map((it) => [it.id, it]));
    const missingFromMemory = [];
    let matchedCount = 0;

    for (const token of tokens) {
      if (selectedRecords.has(token)) {
        matchedCount += 1;
      } else if (pageById.has(token)) {
        selectedRecords.set(token, pageById.get(token));
        matchedCount += 1;
      } else {
        missingFromMemory.push(token);
      }
    }

    const notFound = [];
    const CHUNK = 25;
    for (let i = 0; i < missingFromMemory.length; i += CHUNK) {
      const slice = missingFromMemory.slice(i, i + CHUNK);
      const snaps = await Promise.all(
        slice.map((id) => getDoc(doc(db, COLLECTION_NAME, id)))
      );
      snaps.forEach((snap, idx) => {
        if (snap.exists()) {
          const item = normalizeDoc(snap);
          selectedRecords.set(item.id, item);
          matchedCount += 1;
        } else {
          notFound.push(slice[idx]);
        }
      });
    }

    updateSelectionUi();
    renderCodesList();

    if (notFound.length === 0) {
      setBanner(
        bulkPasteFeedback,
        "success",
        `${matchedCount} código(s) encontrados y marcados para renovar en lote.`
      );
    } else {
      const previewMissing = notFound.slice(0, 8).join(", ");
      const extra = notFound.length > 8 ? ` (+${notFound.length - 8} más)` : "";
      setBanner(
        bulkPasteFeedback,
        matchedCount > 0 ? "warning" : "error",
        `${matchedCount} marcado(s). No encontrados en Firestore: ${previewMissing}${extra}.`
      );
    }
  } catch (err) {
    setBanner(bulkPasteFeedback, "error", `Error al buscar códigos: ${err.message}`);
  } finally {
    bulkMatchBtn.disabled = false;
  }
});

selectPageBtn.addEventListener("click", () => {
  for (const item of currentPageItems) {
    selectedRecords.set(item.id, item);
  }
  updateSelectionUi();
  renderCodesList();
  showToast(`${currentPageItems.length} de la página marcados`);
});

clearSelectionBtn.addEventListener("click", () => {
  selectedRecords.clear();
  bulkPasteFeedback.classList.add("hidden");
  updateSelectionUi();
  if (statusFilter === "SELECTED") {
    resetAndLoadPage();
  } else {
    renderCodesList();
  }
  showToast("Selección limpiada");
});

// Batch renew selected codes (+30 days or chosen duration) in <= 400-op Firestore chunks
bulkRenewBtn.addEventListener("click", async () => {
  if (!currentUser || selectedRecords.size === 0) return;

  const days = getPositiveDays(bulkRenewDaysSelect, 30);
  const targets = Array.from(selectedRecords.values());

  bulkRenewBtn.disabled = true;
  bulkRenewBtn.textContent = `Renovando ${targets.length}...`;

  try {
    const BATCH_LIMIT = 400;
    for (let i = 0; i < targets.length; i += BATCH_LIMIT) {
      const chunk = targets.slice(i, i + BATCH_LIMIT);
      const batch = writeBatch(db);
      for (const item of chunk) {
        const nextExpDate = computeNextExpiresDate(item.expiresAtMs, days);
        batch.update(doc(db, COLLECTION_NAME, item.id), {
          status: "ACTIVE",
          durationDays: days,
          expiresAt: Timestamp.fromDate(nextExpDate),
          updatedAt: serverTimestamp(),
          renewedAt: serverTimestamp()
        });
      }
      await batch.commit();
    }

    selectedRecords.clear();
    bulkPasteInput.value = "";
    setBanner(
      bulkPasteFeedback,
      "success",
      `Se renovaron ${targets.length} código(s) (+${days} días) y se limpió la selección.`
    );
    showToast(`${targets.length} renovados (+${days} días)`);
    updateSelectionUi();
    await Promise.all([refreshServerCounts(), resetAndLoadPage()]);
  } catch (err) {
    setBanner(bulkPasteFeedback, "error", `Error en renovación en lote: ${err.message}`);
    updateSelectionUi();
  }
});

// Generator actions (durationDays & expiresAt ALWAYS mandatory)
newDaysSelect?.addEventListener("change", () => {
  if (newDaysSelect.value !== "custom" && newCustomDaysInput) {
    newCustomDaysInput.value = newDaysSelect.value;
  } else if (newCustomDaysInput) {
    newCustomDaysInput.focus();
    newCustomDaysInput.select();
  }
});

newCustomDaysInput?.addEventListener("input", () => {
  if (!newDaysSelect) return;
  const val = String(newCustomDaysInput.value || "").trim();
  const hasPreset = Array.from(newDaysSelect.options).some(
    (opt) => opt.value !== "custom" && opt.value === val
  );
  newDaysSelect.value = hasPreset ? val : "custom";
});

generateRandomBtn.addEventListener("click", () => {
  newCodeInput.value = generateRandomCode();
  createFeedback.classList.add("hidden");
});

createCodeForm.addEventListener("submit", async (e) => {
  e.preventDefault();
  if (!currentUser) return;

  const code = newCodeInput.value.trim().toUpperCase().replace(/\s+/g, "-");
  const note = newNoteInput.value.trim();
  const days = getCreateDurationDays();
  newCodeInput.value = code;

  if (!code || code.includes("/")) {
    setBanner(createFeedback, "error", "Ingresa un código válido (sin '/').");
    return;
  }
  if (!days) {
    setBanner(createFeedback, "error", "La duración en días es obligatoria (mínimo 1 día, máximo 3650).");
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
        `El código ${code} ya existe. Búscalo y usa Renovar +${days}d.`
      );
      return;
    }

    const expiresAtDate = computeNextExpiresDate(null, days);
    await setDoc(ref, {
      code,
      status: "ACTIVE",
      note,
      durationDays: days,
      expiresAt: Timestamp.fromDate(expiresAtDate),
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp(),
      createdByUid: currentUser.uid
    });

    newCodeInput.value = generateRandomCode();
    newNoteInput.value = "";
    setBanner(
      createFeedback,
      "success",
      `Código ${code} creado (${days} días) y activo hasta ${formatDateTime(expiresAtDate.getTime())}.`
    );
    showToast(`Código ${code} creado (${days}d)`);
    await Promise.all([refreshServerCounts(), resetAndLoadPage()]);
  } catch (err) {
    setBanner(createFeedback, "error", `No se pudo guardar: ${err.message}`);
  } finally {
    createCodeBtn.disabled = false;
  }
});

// Search & status/expiration filters
searchCodesInput.addEventListener("input", () => {
  searchTerm = searchCodesInput.value;
  clearTimeout(searchDebounceTimer);
  searchDebounceTimer = setTimeout(() => {
    resetAndLoadPage();
  }, 260);
});

filterPills.forEach((btn) => {
  btn.addEventListener("click", () => {
    statusFilter = btn.dataset.filter || "ALL";
    filterPills.forEach((b) => b.classList.toggle("active", b === btn));
    resetAndLoadPage();
  });
});

// Pre-fill initial random suggestion
newCodeInput.value = generateRandomCode();
updateSelectionUi();
