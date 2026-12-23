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
  getDocFromServer,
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
const ADMIN_EMAILS = ["appcasanare2027@gmail.com", "andrezmelo13@gmail.com"];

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
const EXPIRING_WINDOW_MS = 5 * DAY_MS;
const EXPIRED_TITLE = "Licencia vencida - Activar aplicación";
const RENEWAL_WHATSAPP_CTA = "Solo WhatsApp: 313 430 3727 / 320 921 7138";
const APP_SCOPES = {
  indriver: {
    key: "indriver",
    prefix: "IND-",
    short: "IND · inDrive",
    label: "ANTHI DRIVER (inDrive)",
    priceRef: "Ref. $5.000",
    badgeClass: "badge-scope-indriver"
  },
  didi: {
    key: "didi",
    prefix: "AD2-",
    short: "AD2 · DRIVER 2",
    label: "ANTHI DRIVER 2",
    priceRef: "Ref. $5.000",
    badgeClass: "badge-scope-didi"
  },
  combo: {
    key: "combo",
    prefix: "CMB-",
    short: "CMB · COMBO",
    label: "Combo (inDrive + ANTHI DRIVER 2)",
    priceRef: "Ref. $7.000–$8.000",
    badgeClass: "badge-scope-combo"
  }
};

// DOM references
const tabPublic = document.getElementById("tab-public");
const tabAdmin = document.getElementById("tab-admin");
const viewPublic = document.getElementById("view-public");
const viewAdmin = document.getElementById("view-admin");

const verifyForm = document.getElementById("verify-form");
const verifyCodeInput = document.getElementById("verify-code-input");
const verifySubmitBtn = document.getElementById("verify-submit-btn");
const verifyResult = document.getElementById("verify-result");
const publicApkLocked = document.getElementById("public-apk-locked");
const publicApkDownloadBtn = document.getElementById("public-apk-download-btn");
const publicDidiApkLocked = document.getElementById("public-didi-apk-locked");
const publicDidiApkDownloadBtn = document.getElementById("public-didi-apk-download-btn");
const publicDidiHint = document.getElementById("public-didi-hint");

const adminAuthGate = document.getElementById("admin-auth-gate");
const adminDashboard = document.getElementById("admin-dashboard");
const googleLoginBtn = document.getElementById("google-login-btn");
const googleLogoutBtn = document.getElementById("google-logout-btn");
const adminAuthError = document.getElementById("admin-auth-error");
const adminEmailLabel = document.getElementById("admin-email-label");
const adminApkDownloadBtn = document.getElementById("admin-apk-download-btn");
const adminApkCopyBtn = document.getElementById("admin-apk-copy-btn");
const adminDidiApkDownloadBtn = document.getElementById("admin-didi-apk-download-btn");
const adminDidiApkCopyBtn = document.getElementById("admin-didi-apk-copy-btn");
const adminDidiHint = document.getElementById("admin-didi-hint");

const statTotal = document.getElementById("stat-total");
const statActive = document.getElementById("stat-active");
const statExpiring = document.getElementById("stat-expiring");
const statExpired = document.getElementById("stat-expired");

const createCodeForm = document.getElementById("create-code-form");
const newScopeSelect = document.getElementById("new-scope-select");
const newCodeInput = document.getElementById("new-code-input");
const newNoteInput = document.getElementById("new-note-input");
const newPhoneInput = document.getElementById("new-phone-input");
const newEmailInput = document.getElementById("new-email-input");
const newChannelInput = document.getElementById("new-channel-input");
const newCurrencyInput = document.getElementById("new-currency-input");
const newAmountInput = document.getElementById("new-amount-input");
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
let editingId = null;
let pendingRenewDays = null;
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

function normalizeAppScope(rawScope, code = "") {
  const val = String(rawScope || "").trim().toLowerCase();
  if (val === "indriver" || val === "didi" || val === "combo") return val;
  const upper = String(code || "").trim().toUpperCase();
  if (upper.startsWith("AD2-")) return "didi";
  if (upper.startsWith("CMB-")) return "combo";
  if (upper.startsWith("IND-")) return "indriver";
  return "indriver";
}

function getAppScopeMeta(scope) {
  return APP_SCOPES[normalizeAppScope(scope)] || APP_SCOPES.indriver;
}

function scopeAllowsTarget(scope, target) {
  const s = normalizeAppScope(scope);
  return s === "combo" || s === target;
}

function getSelectedCreateScope() {
  return normalizeAppScope(newScopeSelect?.value || "indriver");
}

function generateRandomCode(scope = getSelectedCreateScope()) {
  const alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
  const block = () => {
    const bytes = new Uint8Array(4);
    crypto.getRandomValues(bytes);
    return Array.from(bytes, (b) => alphabet[b % alphabet.length]).join("");
  };
  const { prefix } = getAppScopeMeta(scope);
  return `${prefix}${block()}-${block()}`;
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

const DEFAULT_PHONE_PREFIX = "+57";

function sanitizePhoneInput(raw) {
  const stripped = String(raw || "").trim().replace(/[\s\-().]/g, "");
  if (!stripped) return "";
  const deduped = stripped.startsWith("+57+")
    ? `+${stripped.slice(4)}`
    : stripped.startsWith("+5700")
    ? `+${stripped.slice(5)}`
    : stripped;
  const hasPlus = deduped.startsWith("+");
  const digits = deduped.replace(/\D/g, "");
  const collapsed = hasPlus && digits.length === 14 && digits.startsWith("5757")
    ? digits.slice(2)
    : digits;
  const limited = collapsed.slice(0, 15);
  return hasPlus ? `+${limited}` : limited;
}

function bindPhoneSanitizer(inputEl) {
  if (!inputEl) return;
  inputEl.addEventListener("input", () => {
    const sanitized = sanitizePhoneInput(inputEl.value);
    if (sanitized !== inputEl.value) {
      inputEl.value = sanitized;
    }
  });
}

bindPhoneSanitizer(newPhoneInput);

function normalizePhone(raw) {
  const cleaned = String(raw || "").trim().replace(/[\s\-().]/g, "");
  if (!cleaned || cleaned === "+" || cleaned === DEFAULT_PHONE_PREFIX) return "";
  const deduped = cleaned.startsWith("+57+")
    ? `+${cleaned.slice(4)}`
    : cleaned.startsWith("+5700")
    ? `+${cleaned.slice(5)}`
    : cleaned;
  const candidate = deduped.startsWith("00") ? `+${deduped.slice(2)}` : deduped;
  if (!/^\+?\d+$/.test(candidate)) return null;
  if (candidate.startsWith("+")) {
    let digits = candidate.slice(1);
    if (digits.length === 14 && digits.startsWith("5757")) {
      digits = digits.slice(2);
    }
    if (digits.startsWith("57")) {
      return digits.length === 12 ? `+${digits}` : null;
    }
    return digits.length >= 7 && digits.length <= 15 ? `+${digits}` : null;
  }
  if (candidate.length === 10 && candidate.startsWith("3")) return `+57${candidate}`;
  if (candidate.length === 12 && candidate.startsWith("57")) return `+${candidate}`;
  return candidate.length >= 7 && candidate.length <= 15 ? `+${candidate}` : null;
}

function getPhoneSearchVariants(raw) {
  const cleaned = String(raw || "").trim().replace(/[\s\-().]/g, "");
  const digits = cleaned.replace(/\D/g, "");
  if (digits.length < 4) return [];
  const variants = new Set();
  const normalized = normalizePhone(raw);
  if (normalized) variants.add(normalized);
  variants.add(digits);
  if (digits.length >= 7 && digits.length <= 15) variants.add(`+${digits}`);
  if (digits.length === 10 && digits.startsWith("3")) {
    variants.add(`+57${digits}`);
    variants.add(`57${digits}`);
  } else if (digits.length === 12 && digits.startsWith("57")) {
    variants.add(`+${digits}`);
    variants.add(digits.slice(2));
  }
  return Array.from(variants).slice(0, 10);
}

function normalizeEmail(raw) {
  const value = String(raw || "").trim().toLowerCase();
  if (!value) return "";
  if (value.length > 120 || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(value)) return null;
  return value;
}

function parseOptionalAmount(raw) {
  const text = String(raw ?? "").trim().replace(/,/g, ".");
  if (!text) return null;
  const num = Number(text);
  if (!Number.isFinite(num) || num < 0) return Number.NaN;
  return Math.round(num * 100) / 100;
}

function normalizeCurrency(raw, hasPaymentContext = false) {
  const value = String(raw || "").trim().toUpperCase().replace(/[^A-Z]/g, "").slice(0, 6);
  if (value) return value;
  return hasPaymentContext ? "COP" : "";
}

function deriveEstado(status, expiresAtMs) {
  if (expiresAtMs !== null && expiresAtMs <= Date.now()) return "vencida";
  return String(status || "").toUpperCase() === "ACTIVE" ? "activa" : "pausada";
}

function formatPaymentSummary(item) {
  const parts = [];
  if (item.canal_pago) parts.push(item.canal_pago);
  if (item.ultimo_monto !== null) {
    parts.push(`${item.moneda || "COP"} ${item.ultimo_monto.toLocaleString("es-CO")}`);
  } else if (item.moneda) {
    parts.push(item.moneda);
  }
  return parts.length > 0 ? ` · Pago: ${parts.join(" · ")}` : "";
}

function matchesSearch(item, rawQuery) {
  const q = String(rawQuery || "").trim();
  if (!q) return true;
  const lower = q.toLowerCase();
  if (
    item.code.toLowerCase().includes(lower) ||
    item.codigo.toLowerCase().includes(lower) ||
    item.app_scope.toLowerCase().includes(lower) ||
    getAppScopeMeta(item.app_scope).label.toLowerCase().includes(lower) ||
    item.correo.toLowerCase().includes(lower) ||
    item.telefono.toLowerCase().includes(lower) ||
    item.note.toLowerCase().includes(lower)
  ) {
    return true;
  }
  const rawDigits = q.replace(/\D/g, "");
  const qDigits = q.startsWith("00") ? rawDigits.slice(2) : rawDigits;
  if (qDigits.length >= 4) {
    const qLocal = qDigits.length === 12 && qDigits.startsWith("57") ? qDigits.slice(2) : qDigits;
    const recDigits = item.telefono.replace(/\D/g, "");
    const recLocal = recDigits.length === 12 && recDigits.startsWith("57") ? recDigits.slice(2) : recDigits;
    if (
      (recDigits && (recDigits.includes(qDigits) || (qLocal.length >= 7 && recLocal === qLocal))) ||
      item.note.replace(/\D/g, "").includes(qDigits)
    ) {
      return true;
    }
  }
  return false;
}

function normalizeDoc(docSnap) {
  const data = docSnap.data() || {};
  const rawDuration = Number(data.durationDays);
  const rawAmount =
    data.ultimo_monto === null || data.ultimo_monto === "" || data.ultimo_monto === undefined
      ? null
      : Number(data.ultimo_monto);
  const code = String(data.codigo || data.code || docSnap.id).toUpperCase();
  const status = String(data.status || "INACTIVE").toUpperCase();
  const app_scope = normalizeAppScope(data.app_scope, code);
  const expiresAtMs = parseMillis(data.expiresAt) ?? parseMillis(data.fecha_vencimiento);
  return {
    id: docSnap.id,
    code,
    codigo: code,
    app_scope,
    telefono: String(data.telefono || data.phone || "").trim(),
    correo: String(data.correo || data.email || "").trim().toLowerCase(),
    status,
    estado: deriveEstado(status, expiresAtMs),
    note: String(data.note || ""),
    canal_pago: String(data.canal_pago || "").trim(),
    moneda: String(data.moneda || "").trim().toUpperCase(),
    ultimo_monto: Number.isFinite(rawAmount) && rawAmount >= 0 ? rawAmount : null,
    durationDays: Number.isFinite(rawDuration) && rawDuration > 0 ? rawDuration : null,
    expiresAtMs,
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
      label: `Por vencer (<= 5 días): ${dateStr} (restan ${leftText})`,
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

const ADMIN_APK_DOWNLOAD_URL = "https://github.com/ANTHI-DRIVER/DRIVER-ANTHI/releases/download/latest/ouro-indriver.apk";
const INDRIVE_APK_VERSION = "v1.0.0";
// Enlace directo del Release publicado para DiDi (com.anthi.driver.didi).
const DIDI_APK_DOWNLOAD_URL = "https://github.com/ANTHI-DRIVER/ANTHI-DRIVER-DIDI/releases/download/V1.0.0-DIDI/anthi-driver-didi-apk.zip";
const DIDI_APK_VERSION = "V1.0.0-DIDI";
const ONLINE_REVALIDATE_INTERVAL_MS = 2 * 60 * 1000;
const LOCAL_EXPIRY_CHECK_INTERVAL_MS = 15 * 1000;
let verifiedDriverCode = null;
let verifiedDriverScope = null;
let verifiedDriverExpiresAtMs = 0;
let activeObservedCode = "";
let verifyOnlineTimer = null;
let verifyExpiryTimer = null;
let verifyInFlight = false;

["public-indrive-version", "admin-indrive-version"].forEach((id) => {
  const el = document.getElementById(id);
  if (el) el.textContent = INDRIVE_APK_VERSION;
});
["public-didi-version", "admin-didi-version"].forEach((id) => {
  const el = document.getElementById(id);
  if (el) el.textContent = DIDI_APK_VERSION;
});

function setPublicDownloadUnlocked(unlocked, code = "", appScope = "", expiresAtMs = 0) {
  const didiUrl = DIDI_APK_DOWNLOAD_URL.trim();
  const hasDidiUrl = Boolean(didiUrl);
  if (unlocked && code) {
    const scope = normalizeAppScope(appScope, code);
    const allowIndrive = scopeAllowsTarget(scope, "indriver");
    const allowDidi = scopeAllowsTarget(scope, "didi");
    verifiedDriverCode = code;
    verifiedDriverScope = scope;
    verifiedDriverExpiresAtMs = Number(expiresAtMs) || 0;
    activeObservedCode = code;

    if (allowIndrive) {
      if (publicApkLocked) publicApkLocked.classList.add("hidden");
      if (publicApkDownloadBtn) {
        publicApkDownloadBtn.href = ADMIN_APK_DOWNLOAD_URL;
        publicApkDownloadBtn.classList.remove("hidden");
      }
    } else {
      if (publicApkDownloadBtn) {
        publicApkDownloadBtn.href = "#";
        publicApkDownloadBtn.classList.add("hidden");
      }
      if (publicApkLocked) {
        publicApkLocked.textContent = "No incluido en tu plan · Solo AD2";
        publicApkLocked.classList.remove("hidden");
      }
    }

    if (allowDidi && hasDidiUrl) {
      if (publicDidiApkLocked) publicDidiApkLocked.classList.add("hidden");
      if (publicDidiApkDownloadBtn) {
        publicDidiApkDownloadBtn.href = didiUrl;
        publicDidiApkDownloadBtn.classList.remove("hidden");
      }
      if (publicDidiHint) {
        publicDidiHint.textContent = `App independiente (com.anthi.driver.didi) habilitada para ${code}. Se descarga como .zip (anthi-driver-didi-apk.zip) y no reemplaza la instalación de inDrive.`;
      }
    } else if (!allowDidi) {
      if (publicDidiApkDownloadBtn) {
        publicDidiApkDownloadBtn.href = "#";
        publicDidiApkDownloadBtn.classList.add("hidden");
      }
      if (publicDidiApkLocked) {
        publicDidiApkLocked.textContent = "No incluido en tu plan · Solo inDrive";
        publicDidiApkLocked.classList.remove("hidden");
      }
      if (publicDidiHint) {
        publicDidiHint.textContent = `El código ${code} cubre solo inDrive. Para ANTHI DRIVER 2 adquiere plan AD2- o Combo CMB-.`;
      }
    } else {
      if (publicDidiApkDownloadBtn) {
        publicDidiApkDownloadBtn.href = "#";
        publicDidiApkDownloadBtn.classList.add("hidden");
      }
      if (publicDidiApkLocked) {
        publicDidiApkLocked.textContent = "Pendiente de enlace";
        publicDidiApkLocked.classList.remove("hidden");
      }
      if (publicDidiHint) {
        publicDidiHint.textContent = "Instalador separado para ANTHI DRIVER 2. Pendiente configurar enlace de descarga.";
      }
    }
  } else {
    verifiedDriverCode = null;
    verifiedDriverScope = null;
    verifiedDriverExpiresAtMs = 0;
    if (publicApkDownloadBtn) {
      publicApkDownloadBtn.href = "#";
      publicApkDownloadBtn.classList.add("hidden");
    }
    if (publicApkLocked) {
      publicApkLocked.textContent = "Descarga bloqueada · Valida tu código";
      publicApkLocked.classList.remove("hidden");
    }
    if (publicDidiApkDownloadBtn) {
      publicDidiApkDownloadBtn.href = "#";
      publicDidiApkDownloadBtn.classList.add("hidden");
    }
    if (publicDidiApkLocked) {
      publicDidiApkLocked.textContent = hasDidiUrl ? "Descarga bloqueada · Valida tu código" : "Pendiente de enlace";
      publicDidiApkLocked.classList.remove("hidden");
    }
    if (publicDidiHint) {
      publicDidiHint.textContent = hasDidiUrl
        ? "App independiente (com.anthi.driver.didi): se descarga como .zip (anthi-driver-didi-apk.zip) y no reemplaza la instalación de inDrive. Valida un código activo para desbloquear la descarga."
        : "App independiente (com.anthi.driver.didi): se descarga como .zip (anthi-driver-didi-apk.zip) y no reemplaza la instalación de inDrive. Pendiente configurar enlace.";
    }
  }
}
setPublicDownloadUnlocked(false);

if (publicApkDownloadBtn) {
  publicApkDownloadBtn.addEventListener("click", (e) => {
    if (!verifiedDriverCode || !scopeAllowsTarget(verifiedDriverScope, "indriver")) {
      e.preventDefault();
      return;
    }
    publicApkDownloadBtn.href = ADMIN_APK_DOWNLOAD_URL;
  });
}

if (publicDidiApkDownloadBtn) {
  publicDidiApkDownloadBtn.addEventListener("click", (e) => {
    const url = DIDI_APK_DOWNLOAD_URL.trim();
    if (!verifiedDriverCode || !scopeAllowsTarget(verifiedDriverScope, "didi") || !url) {
      e.preventDefault();
      return;
    }
    publicDidiApkDownloadBtn.href = url;
  });
}

verifyCodeInput.addEventListener("input", () => {
  const normalized = verifyCodeInput.value.trim().toUpperCase();
  if (verifiedDriverCode && normalized !== verifiedDriverCode) {
    activeObservedCode = "";
    stopVerifyWatchdogs();
    setPublicDownloadUnlocked(false);
  }
});

function stopVerifyWatchdogs() {
  if (verifyOnlineTimer) {
    clearInterval(verifyOnlineTimer);
    verifyOnlineTimer = null;
  }
  if (verifyExpiryTimer) {
    clearTimeout(verifyExpiryTimer);
    verifyExpiryTimer = null;
  }
}

function scheduleLocalExpiryCheck() {
  if (verifyExpiryTimer) {
    clearTimeout(verifyExpiryTimer);
    verifyExpiryTimer = null;
  }
  if (!verifiedDriverCode || !verifiedDriverExpiresAtMs) return;
  const remainingMs = verifiedDriverExpiresAtMs - Date.now();
  if (remainingMs <= 0) {
    const expiredCode = verifiedDriverCode;
    const scopeMeta = getAppScopeMeta(verifiedDriverScope);
    const expMs = verifiedDriverExpiresAtMs;
    setPublicDownloadUnlocked(false);
    setBanner(
      verifyResult,
      "warning",
      `${EXPIRED_TITLE} · Código ${expiredCode} (${scopeMeta.label}). Venció el ${formatDateTime(expMs)}. Descarga bloqueada. ${RENEWAL_WHATSAPP_CTA}`
    );
    stopVerifyWatchdogs();
    return;
  }
  const waitMs = Math.max(1000, Math.min(LOCAL_EXPIRY_CHECK_INTERVAL_MS, remainingMs));
  verifyExpiryTimer = setTimeout(() => {
    scheduleLocalExpiryCheck();
  }, waitMs);
}

function startVerifyWatchdogs(code) {
  activeObservedCode = code;
  if (!verifyOnlineTimer) {
    verifyOnlineTimer = setInterval(() => {
      if (!document.hidden && activeObservedCode) {
        verifyPublicCode(activeObservedCode, { silent: true });
      }
    }, ONLINE_REVALIDATE_INTERVAL_MS);
  }
  scheduleLocalExpiryCheck();
}

async function verifyPublicCode(rawCode, { silent = false } = {}) {
  const code = String(rawCode || "").trim().toUpperCase();
  if (!code || code.includes("/")) return;
  if (verifyInFlight) return;
  verifyInFlight = true;

  if (!silent) {
    verifyCodeInput.value = code;
    setPublicDownloadUnlocked(false);
    verifySubmitBtn.disabled = true;
    verifyResult.classList.add("hidden");
  }

  try {
    const docRef = doc(db, COLLECTION_NAME, code);
    let snap;
    try {
      snap = await getDocFromServer(docRef);
    } catch (serverErr) {
      if (silent) {
        // Mantén el corte local por expiración si no hay red temporalmente
        scheduleLocalExpiryCheck();
        return;
      }
      snap = await getDoc(docRef);
    }

    if (!snap.exists()) {
      setPublicDownloadUnlocked(false);
      stopVerifyWatchdogs();
      activeObservedCode = "";
      setBanner(
        verifyResult,
        "error",
        `El código ${code} no existe en ouro-indriver.`
      );
      return;
    }

    const item = normalizeDoc(snap);
    const scopeMeta = getAppScopeMeta(item.app_scope);
    const now = Date.now();
    const hasExpires = Boolean(item.expiresAtMs && item.expiresAtMs > 0);
    const isExpired = !hasExpires || item.expiresAtMs <= now;

    if (item.status !== "ACTIVE") {
      setPublicDownloadUnlocked(false);
      activeObservedCode = code;
      stopVerifyWatchdogs();
      setBanner(
        verifyResult,
        "warning",
        `${EXPIRED_TITLE} · Código ${code} (${scopeMeta.label}) en estado ${item.status || "INACTIVE"}. Descarga bloqueada. ${RENEWAL_WHATSAPP_CTA}`
      );
      return;
    }

    if (isExpired) {
      setPublicDownloadUnlocked(false);
      activeObservedCode = code;
      stopVerifyWatchdogs();
      const detail = hasExpires
        ? `Venció el ${formatDateTime(item.expiresAtMs)}.`
        : "Sin fecha de vencimiento (expiresAt).";
      setBanner(
        verifyResult,
        "warning",
        `${EXPIRED_TITLE} · Código ${code} (${scopeMeta.label}). ${detail} Descarga bloqueada. ${RENEWAL_WHATSAPP_CTA}`
      );
      return;
    }

    const diffMs = item.expiresAtMs - now;
    const isExpiringSoon = diffMs <= EXPIRING_WINDOW_MS;
    setPublicDownloadUnlocked(true, code, item.app_scope, item.expiresAtMs);
    startVerifyWatchdogs(code);
    if (isExpiringSoon) {
      setBanner(
        verifyResult,
        "warning",
        `Licencia ${code} ACTIVA · Plan: ${scopeMeta.label}. Aviso: vence en ${formatRemainingTime(diffMs)} (${formatDateTime(item.expiresAtMs)}). Actualiza tu pago o acreditación. ${RENEWAL_WHATSAPP_CTA}`
      );
    } else {
      setBanner(
        verifyResult,
        "success",
        `Licencia ${code} ACTIVA · Plan: ${scopeMeta.label}. Vigencia hasta ${formatDateTime(item.expiresAtMs)}. Descarga habilitada.`
      );
    }
  } catch (err) {
    if (!silent) {
      setBanner(
        verifyResult,
        "error",
        `No se pudo verificar el código: ${err.message}`
      );
    }
  } finally {
    verifyInFlight = false;
    if (!silent) {
      verifySubmitBtn.disabled = false;
    }
  }
}

// Public single-document verification (never lists collection)
verifyForm.addEventListener("submit", async (e) => {
  e.preventDefault();
  await verifyPublicCode(verifyCodeInput.value, { silent: false });
});

document.addEventListener("visibilitychange", () => {
  if (!document.hidden && activeObservedCode) {
    scheduleLocalExpiryCheck();
    verifyPublicCode(activeObservedCode, { silent: true });
  }
});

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

if (adminApkDownloadBtn) {
  adminApkDownloadBtn.addEventListener("click", (e) => {
    if (!currentUser) {
      e.preventDefault();
      return;
    }
    adminApkDownloadBtn.href = ADMIN_APK_DOWNLOAD_URL;
  });
}

if (adminApkCopyBtn) {
  adminApkCopyBtn.addEventListener("click", async () => {
    if (!currentUser) return;
    try {
      await navigator.clipboard.writeText(ADMIN_APK_DOWNLOAD_URL);
      showToast("Enlace APK inDrive copiado");
    } catch {
      showToast("No se pudo copiar al portapapeles");
    }
  });
}

function syncAdminDidiControls(isAuthorized) {
  const url = DIDI_APK_DOWNLOAD_URL.trim();
  const ready = Boolean(isAuthorized && url);
  if (adminDidiApkDownloadBtn) {
    adminDidiApkDownloadBtn.href = ready ? url : "#";
    adminDidiApkDownloadBtn.classList.toggle("is-disabled-link", !url);
    adminDidiApkDownloadBtn.setAttribute("aria-disabled", String(!ready));
    adminDidiApkDownloadBtn.textContent = url ? "Descargar ANTHI DRIVER 2 (.zip)" : "Pendiente de enlace";
  }
  if (adminDidiApkCopyBtn) {
    adminDidiApkCopyBtn.disabled = !ready;
  }
  if (adminDidiHint) {
    adminDidiHint.textContent = url
      ? "App independiente (com.anthi.driver.didi) · Release V1.0.0-DIDI en .zip (anthi-driver-didi-apk.zip). No reemplaza la instalación de inDrive."
      : "App independiente (com.anthi.driver.didi): configura DIDI_APK_DOWNLOAD_URL en docs/app.js.";
  }
}
syncAdminDidiControls(false);

if (adminDidiApkDownloadBtn) {
  adminDidiApkDownloadBtn.addEventListener("click", (e) => {
    const url = DIDI_APK_DOWNLOAD_URL.trim();
    if (!currentUser || !url) {
      e.preventDefault();
      return;
    }
    adminDidiApkDownloadBtn.href = url;
  });
}

if (adminDidiApkCopyBtn) {
  adminDidiApkCopyBtn.addEventListener("click", async () => {
    const url = DIDI_APK_DOWNLOAD_URL.trim();
    if (!currentUser || !url) return;
    try {
      await navigator.clipboard.writeText(url);
      showToast("Enlace APK ANTHI DRIVER 2 copiado");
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
    if (adminApkDownloadBtn) adminApkDownloadBtn.href = "#";
    syncAdminDidiControls(false);
    adminAuthGate.classList.remove("hidden");
    adminDashboard.classList.add("hidden");
    return;
  }

  if (!isAuthorizedAdmin(user)) {
    const rejectedEmail = user.email || "Cuenta no autorizada";
    currentUser = null;
    if (adminApkDownloadBtn) adminApkDownloadBtn.href = "#";
    syncAdminDidiControls(false);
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
  if (adminApkDownloadBtn) adminApkDownloadBtn.href = ADMIN_APK_DOWNLOAD_URL;
  syncAdminDidiControls(true);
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
  editingId = null;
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
    const allSelected = Array.from(selectedRecords.values()).filter((item) =>
      matchesSearch(item, trimmedSearch)
    );
    const start = pageIndex * PAGE_SIZE;
    currentPageItems = allSelected.slice(start, start + PAGE_SIZE);
    hasNextPage = start + PAGE_SIZE < allSelected.length;
    renderCodesList();
    updatePaginationUi(allSelected.length);
    return;
  }

  try {
    const colRef = collection(db, COLLECTION_NAME);

    // Fast lookup by code, normalized phone (with/without +57), or email without composite indexes
    if (trimmedSearch.length > 0) {
      const upper = trimmedSearch.toUpperCase();
      const lower = trimmedSearch.toLowerCase();
      const isPhoneLike = /^[\d\s+\-().]+$/.test(trimmedSearch);
      const phoneDigits = trimmedSearch.replace(/\D/g, "");
      const phoneVariants = isPhoneLike ? getPhoneSearchVariants(trimmedSearch) : [];
      const phoneNorm = isPhoneLike ? normalizePhone(trimmedSearch) : null;
      const phonePrefixes = new Set();
      if (isPhoneLike && phoneDigits.length >= 4) {
        if (phoneNorm) phonePrefixes.add(phoneNorm);
        if (!trimmedSearch.startsWith("+") && !trimmedSearch.startsWith("00") && phoneDigits.startsWith("3") && phoneDigits.length <= 10) {
          phonePrefixes.add(`+57${phoneDigits}`);
        } else if (!phoneNorm) {
          phonePrefixes.add(`+${phoneDigits.replace(/^00/, "")}`);
        }
      }

      const lookups = [
        getDocs(
          query(
            colRef,
            where("codigo", ">=", upper),
            where("codigo", "<=", `${upper}\uf8ff`),
            limit(PAGE_SIZE)
          )
        )
      ];
      if (!upper.includes("/")) {
        if (!upper.includes(" ")) lookups.push(getDoc(doc(db, COLLECTION_NAME, upper)));
        lookups.push(
          getDocs(
            query(
              colRef,
              where(documentId(), ">=", upper),
              where(documentId(), "<=", `${upper}\uf8ff`),
              limit(PAGE_SIZE)
            )
          )
        );
      }

      if (phoneVariants.length > 0) {
        lookups.push(getDocs(query(colRef, where("telefono", "in", phoneVariants), limit(PAGE_SIZE))));
      }
      phonePrefixes.forEach((prefix) => {
        lookups.push(
          getDocs(
            query(
              colRef,
              where("telefono", ">=", prefix),
              where("telefono", "<=", `${prefix}\uf8ff`),
              limit(PAGE_SIZE)
            )
          )
        );
      });
      if (lower.includes("@") || (lower.length >= 3 && !isPhoneLike)) {
        lookups.push(
          getDocs(
            query(
              colRef,
              where("correo", ">=", lower),
              where("correo", "<=", `${lower}\uf8ff`),
              limit(PAGE_SIZE)
            )
          )
        );
      }

      const results = await Promise.allSettled(lookups);
      const merged = new Map();
      results.forEach((res) => {
        if (res.status !== "fulfilled" || !res.value) return;
        if (typeof res.value.exists === "function" && res.value.exists()) {
          const item = normalizeDoc(res.value);
          merged.set(item.id, item);
        } else if (Array.isArray(res.value.docs)) {
          res.value.docs.forEach((d) => {
            const item = normalizeDoc(d);
            merged.set(item.id, item);
          });
        }
      });

      // Fallback scan for partial substrings or legacy records with phone inside note
      if (merged.size === 0) {
        const fallbackSnap = await getDocs(query(colRef, orderBy(documentId()), limit(300)));
        fallbackSnap.docs.forEach((d) => {
          const item = normalizeDoc(d);
          if (matchesSearch(item, trimmedSearch)) {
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
    const errEl = document.createElement("p");
    errEl.className = "empty-state";
    errEl.textContent = `Error leyendo Firestore: ${err.message}`;
    codesListEl.replaceChildren(errEl);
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
  editingId = null;
  await loadCurrentPage();
});

pageNextBtn.addEventListener("click", async () => {
  if (!hasNextPage) return;
  pageIndex += 1;
  editingId = null;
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
      statusBadge.textContent = expiry.state === "missing" ? "SIN EXPIRACIÓN" : "VENCIDA";
    } else if (!isActive) {
      statusBadge.className = "badge badge-inactive";
      statusBadge.textContent = "PAUSADA";
    } else if (expiry.state === "expiring") {
      statusBadge.className = "badge badge-inactive";
      statusBadge.textContent = "ACTIVA · POR VENCER";
    } else {
      statusBadge.className = "badge badge-active";
      statusBadge.textContent = "ACTIVA";
    }
    const scopeMeta = getAppScopeMeta(item.app_scope);
    const scopeBadge = document.createElement("span");
    scopeBadge.className = `badge ${scopeMeta.badgeClass}`;
    scopeBadge.textContent = scopeMeta.short;
    top.append(codeEl, scopeBadge, statusBadge);

    const contactLine = document.createElement("div");
    contactLine.className = "code-contact";
    contactLine.textContent = `${item.telefono || "Sin teléfono"} · ${item.correo || "Sin correo"}`;

    const expiryLine = document.createElement("div");
    expiryLine.className = `code-expiry mono ${expiry.className}`;
    expiryLine.textContent = expiry.label;

    const meta = document.createElement("div");
    meta.className = "code-meta";
    const noteText = item.note ? item.note : "Sin nota";
    const planText = item.durationDays ? ` · Plan ${item.durationDays}d` : "";
    const paymentText = formatPaymentSummary(item);
    meta.textContent = `${noteText}${planText}${paymentText} · Actualizado: ${formatDateTime(item.updatedAtMs || item.createdAtMs)}`;

    main.append(top, contactLine, expiryLine, meta);
    selectWrap.append(checkbox, main);

    const actions = document.createElement("div");
    actions.className = "code-actions";

    const createRenewButton = (days, label) => {
      const btn = document.createElement("button");
      btn.type = "button";
      btn.className = "btn btn-emerald btn-sm";
      btn.textContent = label;
      btn.addEventListener("click", async () => {
        if (!item.telefono) {
          editingId = item.id;
          pendingRenewDays = days;
          renderCodesList();
          return;
        }
        btn.disabled = true;
        const nextExpDate = computeNextExpiresDate(item.expiresAtMs, days);
        const nextTs = Timestamp.fromDate(nextExpDate);
        try {
          await updateDoc(doc(db, COLLECTION_NAME, item.id), {
            code: item.code,
            codigo: item.code,
            status: "ACTIVE",
            estado: "activa",
            durationDays: days,
            expiresAt: nextTs,
            fecha_vencimiento: nextTs,
            updatedAt: serverTimestamp(),
            renewedAt: serverTimestamp()
          });
          item.status = "ACTIVE";
          item.estado = "activa";
          item.durationDays = days;
          item.expiresAtMs = nextExpDate.getTime();
          item.updatedAtMs = Date.now();
          if (selectedRecords.has(item.id)) {
            selectedRecords.set(item.id, item);
          }
          showToast(`${item.code} renovado +${days} días`);
          renderCodesList();
          refreshServerCounts();
        } catch (err) {
          showToast(`Error: ${err.message}`);
          btn.disabled = false;
        }
      });
      return btn;
    };

    const renew30Btn = createRenewButton(30, "+30 días");
    actions.append(renew30Btn);
    if (renewDays !== 30) {
      actions.append(createRenewButton(renewDays, `+${renewDays}d`));
    }

    const editBtn = document.createElement("button");
    editBtn.type = "button";
    editBtn.className = "btn btn-ghost btn-sm";
    editBtn.textContent = editingId === item.id ? "Cerrar" : "Editar";
    editBtn.addEventListener("click", () => {
      editingId = editingId === item.id ? null : item.id;
      pendingRenewDays = null;
      renderCodesList();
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
        code: item.code,
        codigo: item.code,
        status: nextStatus,
        updatedAt: serverTimestamp()
      };
      // Ensure no ACTIVE code is left without a valid future expiresAt
      let nextExpMs = item.expiresAtMs;
      if (nextStatus === "ACTIVE" && (!nextExpMs || nextExpMs <= Date.now())) {
        const nextExpDate = computeNextExpiresDate(null, renewDays);
        nextExpMs = nextExpDate.getTime();
        const nextTs = Timestamp.fromDate(nextExpDate);
        payload.expiresAt = nextTs;
        payload.fecha_vencimiento = nextTs;
        payload.durationDays = renewDays;
      } else if (nextExpMs) {
        payload.fecha_vencimiento = Timestamp.fromMillis(nextExpMs);
      }
      payload.estado = deriveEstado(nextStatus, nextExpMs);
      try {
        await updateDoc(doc(db, COLLECTION_NAME, item.id), payload);
        item.status = nextStatus;
        item.estado = payload.estado;
        item.expiresAtMs = nextExpMs;
        if (payload.durationDays) item.durationDays = payload.durationDays;
        item.updatedAtMs = Date.now();
        if (selectedRecords.has(item.id)) {
          selectedRecords.set(item.id, item);
        }
        showToast(`${item.code} → ${payload.estado.toUpperCase()}`);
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
        if (editingId === item.id) {
          editingId = null;
          pendingRenewDays = null;
        }
        updateSelectionUi();
        showToast(`Eliminado: ${item.code}`);
        await Promise.all([refreshServerCounts(), loadCurrentPage()]);
      } catch (err) {
        showToast(`Error: ${err.message}`);
        deleteBtn.disabled = false;
      }
    });

    actions.append(editBtn, copyBtn, toggleBtn, deleteBtn);
    row.append(selectWrap, actions);

    if (editingId === item.id) {
      const renewForEdit = pendingRenewDays > 0 ? pendingRenewDays : 0;
      const editForm = document.createElement("form");
      editForm.className = "inline-edit-panel";

      if (renewForEdit) {
        const renewHint = document.createElement("p");
        renewHint.className = "code-meta";
        renewHint.style.color = "var(--amber, #fbbf24)";
        renewHint.style.margin = "0 0 6px 0";
        renewHint.textContent = `Licencia sin celular: ingrésalo para vincularlo y renovar +${renewForEdit} días.`;
        editForm.appendChild(renewHint);
      }

      const contactGrid = document.createElement("div");
      contactGrid.className = "inline-edit-grid";

      const phoneField = document.createElement("input");
      phoneField.type = "tel";
      phoneField.className = "input mono";
      phoneField.placeholder = "+573001234567";
      phoneField.maxLength = 24;
      phoneField.value = item.telefono || DEFAULT_PHONE_PREFIX;
      phoneField.setAttribute("aria-label", "Celular");
      bindPhoneSanitizer(phoneField);

      const scopeField = document.createElement("select");
      scopeField.className = "input select-compact";
      scopeField.setAttribute("aria-label", "App o combo del código");
      for (const opt of [
        { value: "indriver", text: "inDrive (IND- · ref $5.000)" },
        { value: "didi", text: "ANTHI DRIVER 2 (AD2- · ref $5.000)" },
        { value: "combo", text: "Combo (CMB- · ref $7.000–$8.000)" }
      ]) {
        const option = document.createElement("option");
        option.value = opt.value;
        option.textContent = opt.text;
        scopeField.appendChild(option);
      }
      scopeField.value = normalizeAppScope(item.app_scope, item.code);

      const emailField = document.createElement("input");
      emailField.type = "email";
      emailField.className = "input";
      emailField.placeholder = "correo@ejemplo.com";
      emailField.maxLength = 120;
      emailField.value = item.correo;
      emailField.setAttribute("aria-label", "Correo electrónico");
      contactGrid.append(phoneField, emailField, scopeField);

      const paymentGrid = document.createElement("div");
      paymentGrid.className = "inline-edit-payment";

      const channelField = document.createElement("input");
      channelField.type = "text";
      channelField.className = "input";
      channelField.placeholder = "Canal de pago (ej. Nequi)";
      channelField.maxLength = 40;
      channelField.value = item.canal_pago;
      channelField.setAttribute("aria-label", "Canal de pago");

      const currencyField = document.createElement("input");
      currencyField.type = "text";
      currencyField.className = "input mono uppercase-input";
      currencyField.placeholder = "COP";
      currencyField.maxLength = 6;
      currencyField.value = item.moneda;
      currencyField.setAttribute("aria-label", "Moneda");

      const amountField = document.createElement("input");
      amountField.type = "number";
      amountField.min = "0";
      amountField.step = "any";
      amountField.className = "input mono";
      amountField.placeholder = "Último monto";
      amountField.value = item.ultimo_monto !== null ? String(item.ultimo_monto) : "";
      amountField.setAttribute("aria-label", "Último monto");
      paymentGrid.append(channelField, currencyField, amountField);

      const editActions = document.createElement("div");
      editActions.className = "inline-edit-actions";

      const editError = document.createElement("span");
      editError.className = "inline-edit-error hidden";

      const cancelEditBtn = document.createElement("button");
      cancelEditBtn.type = "button";
      cancelEditBtn.className = "btn btn-ghost btn-sm";
      cancelEditBtn.textContent = "Cancelar";
      cancelEditBtn.addEventListener("click", () => {
        editingId = null;
        pendingRenewDays = null;
        renderCodesList();
      });

      const saveEditBtn = document.createElement("button");
      saveEditBtn.type = "submit";
      saveEditBtn.className = "btn btn-primary btn-sm";
      saveEditBtn.textContent = renewForEdit ? `Guardar y renovar +${renewForEdit}d` : "Guardar datos";

      editActions.append(editError, cancelEditBtn, saveEditBtn);
      editForm.append(contactGrid, paymentGrid, editActions);

      editForm.addEventListener("submit", async (e) => {
        e.preventDefault();
        const showErr = (msg) => {
          editError.textContent = msg;
          editError.classList.remove("hidden");
        };
        const rawScope = String(scopeField.value || "").trim().toLowerCase();
        if (!Object.prototype.hasOwnProperty.call(APP_SCOPES, rawScope)) {
          return showErr("Selecciona una app o combo válido (inDrive, ANTHI DRIVER 2 o Combo).");
        }
        const appScope = rawScope;
        const telefono = normalizePhone(phoneField.value);
        const correo = normalizeEmail(emailField.value);
        const canalPago = String(channelField.value || "").trim().slice(0, 40);
        const ultimoMonto = parseOptionalAmount(amountField.value);
        const moneda = normalizeCurrency(
          currencyField.value,
          Boolean(canalPago || (ultimoMonto !== null && !Number.isNaN(ultimoMonto)))
        );
        if (telefono === null) return showErr("Celular inválido. Para Colombia son 10 dígitos tras +57 (ej. +573001234567).");
        if (correo === null) return showErr("Correo electrónico inválido.");
        if (Number.isNaN(ultimoMonto)) return showErr("Último monto inválido.");

        saveEditBtn.disabled = true;
        try {
          const estado = renewForEdit ? "activa" : deriveEstado(item.status, item.expiresAtMs);
          const payload = {
            code: item.code,
            codigo: item.code,
            app_scope: appScope,
            telefono,
            correo,
            canal_pago: canalPago,
            moneda,
            ultimo_monto: ultimoMonto,
            estado,
            updatedAt: serverTimestamp()
          };
          let nextExpMs = item.expiresAtMs;
          if (renewForEdit) {
            const nextExpDate = computeNextExpiresDate(item.expiresAtMs, renewForEdit);
            const nextTs = Timestamp.fromDate(nextExpDate);
            nextExpMs = nextExpDate.getTime();
            payload.status = "ACTIVE";
            payload.durationDays = renewForEdit;
            payload.expiresAt = nextTs;
            payload.fecha_vencimiento = nextTs;
            payload.renewedAt = serverTimestamp();
          } else if (item.expiresAtMs) {
            payload.fecha_vencimiento = Timestamp.fromMillis(item.expiresAtMs);
          }
          await updateDoc(doc(db, COLLECTION_NAME, item.id), payload);
          item.app_scope = appScope;
          item.telefono = telefono;
          item.correo = correo;
          item.canal_pago = canalPago;
          item.moneda = moneda;
          item.ultimo_monto = ultimoMonto;
          item.estado = estado;
          if (renewForEdit) {
            item.status = "ACTIVE";
            item.durationDays = renewForEdit;
            item.expiresAtMs = nextExpMs;
          }
          item.updatedAtMs = Date.now();
          if (selectedRecords.has(item.id)) selectedRecords.set(item.id, item);
          editingId = null;
          pendingRenewDays = null;
          showToast(renewForEdit ? `${item.code} guardado y renovado +${renewForEdit} días` : `Datos actualizados: ${item.code}`);
          renderCodesList();
          if (renewForEdit) refreshServerCounts();
        } catch (err) {
          showErr(`Error al guardar: ${err.message}`);
          saveEditBtn.disabled = false;
        }
      });

      row.appendChild(editForm);
      if (renewForEdit) {
        requestAnimationFrame(() => {
          phoneField.focus();
          const end = phoneField.value.length;
          phoneField.setSelectionRange?.(end, end);
        });
      }
    }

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
        const nextTs = Timestamp.fromDate(nextExpDate);
        batch.update(doc(db, COLLECTION_NAME, item.id), {
          code: item.code,
          codigo: item.code,
          status: "ACTIVE",
          estado: "activa",
          durationDays: days,
          expiresAt: nextTs,
          fecha_vencimiento: nextTs,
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

function syncScopeGeneratorHints() {
  const scope = getSelectedCreateScope();
  const meta = getAppScopeMeta(scope);
  if (newCodeInput) {
    newCodeInput.placeholder = `${meta.prefix}XXXX-XXXX`;
    const cur = newCodeInput.value.trim().toUpperCase();
    if (!cur || /^(IND|AD2|CMB|RP)-[A-Z0-9-]+$/.test(cur)) {
      const rest = cur.replace(/^(IND|AD2|CMB|RP)-/, "");
      newCodeInput.value = rest ? `${meta.prefix}${rest}` : generateRandomCode(scope);
    }
  }
  if (newAmountInput) {
    newAmountInput.placeholder = `Último monto (${meta.priceRef})`;
  }
}

newScopeSelect?.addEventListener("change", syncScopeGeneratorHints);

generateRandomBtn.addEventListener("click", () => {
  newCodeInput.value = generateRandomCode(getSelectedCreateScope());
  createFeedback.classList.add("hidden");
});

createCodeForm.addEventListener("submit", async (e) => {
  e.preventDefault();
  if (!currentUser) return;

  const rawScope = String(newScopeSelect?.value || "").trim().toLowerCase();
  if (!Object.prototype.hasOwnProperty.call(APP_SCOPES, rawScope)) {
    setBanner(createFeedback, "error", "Selecciona la app o combo obligatorio (inDrive, ANTHI DRIVER 2 o Combo).");
    newScopeSelect?.focus();
    return;
  }
  const appScope = rawScope;
  const scopeMeta = getAppScopeMeta(appScope);
  const code = newCodeInput.value.trim().toUpperCase().replace(/\s+/g, "-");
  const note = newNoteInput.value.trim().slice(0, 120);
  const telefono = normalizePhone(newPhoneInput?.value);
  const rawCorreo = normalizeEmail(newEmailInput?.value);
  const canalPago = String(newChannelInput?.value || "").trim().slice(0, 40);
  const ultimoMonto = parseOptionalAmount(newAmountInput?.value);
  const moneda = normalizeCurrency(
    newCurrencyInput?.value,
    Boolean(canalPago || (ultimoMonto !== null && !Number.isNaN(ultimoMonto)))
  );
  const days = getCreateDurationDays();
  newCodeInput.value = code;

  if (!code || code.includes("/")) {
    setBanner(createFeedback, "error", "Ingresa un código válido (sin '/').");
    return;
  }
  if (telefono === "") {
    setBanner(createFeedback, "error", "El celular es obligatorio (ej. +573001234567).");
    newPhoneInput?.focus();
    return;
  }
  if (telefono === null) {
    setBanner(createFeedback, "error", "Celular inválido. Para Colombia son 10 dígitos tras +57 (ej. +573001234567).");
    newPhoneInput?.focus();
    return;
  }
  if (rawCorreo === null) {
    setBanner(createFeedback, "error", "Correo electrónico inválido.");
    return;
  }
  const correo = rawCorreo || normalizeEmail(currentUser?.email) || "";
  if (Number.isNaN(ultimoMonto)) {
    setBanner(createFeedback, "error", "Último monto inválido. Debe ser un número mayor o igual a 0.");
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
        `El código ${code} ya existe. Búscalo y usa +30 días.`
      );
      return;
    }

    const expiresAtDate = computeNextExpiresDate(null, days);
    const expiresTs = Timestamp.fromDate(expiresAtDate);
    await setDoc(ref, {
      code,
      codigo: code,
      app_scope: appScope,
      telefono,
      correo,
      status: "ACTIVE",
      estado: "activa",
      note,
      canal_pago: canalPago,
      moneda,
      ultimo_monto: ultimoMonto,
      durationDays: days,
      expiresAt: expiresTs,
      fecha_vencimiento: expiresTs,
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp(),
      createdByUid: currentUser.uid
    });

    newCodeInput.value = generateRandomCode(appScope);
    newNoteInput.value = "";
    if (newPhoneInput) newPhoneInput.value = DEFAULT_PHONE_PREFIX;
    if (newEmailInput) newEmailInput.value = "";
    if (newChannelInput) newChannelInput.value = "";
    if (newCurrencyInput) newCurrencyInput.value = "";
    if (newAmountInput) newAmountInput.value = "";
    setBanner(
      createFeedback,
      "success",
      `Código ${code} (${scopeMeta.label}) creado (${days} días) y activo hasta ${formatDateTime(expiresAtDate.getTime())}.`
    );
    showToast(`Código ${code} · ${scopeMeta.short} (${days}d)`);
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
syncScopeGeneratorHints();
updateSelectionUi();

// Auto-verificación si el portal se abre con ?code=CODIGO (enlace desde la app)
const initialCodeParam = new URLSearchParams(window.location.search).get("code");
if (initialCodeParam) {
  const cleanInitialCode = initialCodeParam.trim().toUpperCase();
  if (cleanInitialCode && !cleanInitialCode.includes("/")) {
    verifyCodeInput.value = cleanInitialCode;
    verifyPublicCode(cleanInitialCode, { silent: false });
  }
}
