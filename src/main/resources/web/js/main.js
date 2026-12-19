import {API} from './api.js';
import {TextEditor} from './text-editor.js';
import {Templates} from './templates.js';
import {NodeEditor} from './node-editor.js';
import {LunexEditor} from './lunex-editor.js';

let currentWorkspace = "default";
let activeLockedFile = "";
let selectedFileInExplorer = null;
let isEditorInitialized = false;

// 現在のページがEntityモードかどうか
const isEntityMode = window.EDITOR_TYPE === 'entity';

function showToast(message, type = 'info') {
    const container = document.getElementById('toast-container');
    const toast = document.createElement('div');

    let icon = 'ℹ️';
    if (type === 'success') icon = '✅';
    if (type === 'error') icon = '❌';
    if (type === 'warning') icon = '⚠️';

    toast.className = `toast ${type}`;
    toast.innerHTML = `<span>${icon}</span> <span>${message.replace(/\n/g, '<br>')}</span>`;

    container.appendChild(toast);

    setTimeout(() => toast.classList.add('show'), 10);
    setTimeout(() => {
        toast.classList.remove('show');
        setTimeout(() => toast.remove(), 300);
    }, 3000);
}

function clearSessionData() {
    sessionStorage.removeItem("currentFilePath");
    sessionStorage.removeItem("draft_code");
}

/** 新しいファイル（PL-6c から Lunex Script）。ないファイルを開くと、ホストのひな形が入る（script_open の template）。 */
async function createNewFile() {
    if (activeLockedFile) return;

    const nameInput = document.getElementById('program-name-input');
    const name = "untitled.lx";
    if (nameInput) {
        nameInput.value = name;
        nameInput.focus();
        nameInput.select();
    }
    clearSessionData();
    await openLunex(`${currentWorkspace}/${name}`);
}

/** 拡張子を足さない名前に .lx を足す（サーバーの ProgramFiles.withKnownExtension と同じ規則。PL-6c）。 */
const KNOWN_EXTENSIONS = [".lx", ".lua", ".html", ".css", ".json", ".txt"];

function withKnownExtension(name) {
    if (!name || name.endsWith("/")) return name;
    const lower = name.toLowerCase();
    return KNOWN_EXTENSIONS.some(ext => lower.endsWith(ext)) ? name : `${name}.lx`;
}

/** 名前の欄の値を、拡張子をそろえて返す（欄も書き換える）。 */
function normalizedNameInput() {
    const nameInput = document.getElementById('program-name-input');
    if (!nameInput) return "";
    const name = withKnownExtension(nameInput.value.trim());
    if (name !== nameInput.value) nameInput.value = name;
    return name;
}

// ==========================================
// Lunex Script（.lx）: 開く・保存は script_open / script_save（PL-4）。ブロック表示と、エンティティのページの .lx は PL-5
// ==========================================

function isLunexName(name) {
    return !!name && name.toLowerCase().endsWith('.lx');
}

/** エンティティのページ: .lx なら文字とブロックの編集器、それ以外は BT のノードの画面を見せる。 */
function showLunexWorkspace(on) {
    if (!isEntityMode) return;
    const nodes = document.getElementById('node-editor-area');
    const area = document.getElementById('editor-area');
    const host = document.getElementById('lunex-host-select');
    if (nodes) nodes.classList.toggle('hidden', on);
    if (area) area.classList.toggle('hidden', !on);
    if (host) host.classList.toggle('hidden', !on);
    if (on && TextEditor.editorInstance) setTimeout(() => TextEditor.editorInstance.layout(), 0);
}

/** エンティティのページで選んだホスト（mob: この個体のプログラム、ai: AI の定義）。マシンのページは既定（machine）。 */
function lunexHost() {
    const select = document.getElementById('lunex-host-select');
    return isEntityMode && select ? select.value : "";
}

/** ワークスペースを読み書きできない（PL-6c: OP・1 人用のワールドの持ち主・ゲームの中でそのマシンかモブを開いた人だけ）。 */
const NO_ACCESS_MESSAGE = "You cannot edit this workspace.\nOpen the machine (terminal: /edit) or the mob (tablet) in the game first.";

/** 共有 AI の定義の置き場所（PE-5。ワールドのフォルダ lunex_ai。保存はサーバーの OP だけ）。 */
const AI_WORKSPACE = "lunex_ai";

/** ホストが ai なら、ワークスペースを lunex_ai に替えた名前（AI の定義は個体のワークスペースに置かない）。 */
function lunexDocName(fullName) {
    if (lunexHost() !== "ai" || fullName.startsWith(`${AI_WORKSPACE}/`)) return fullName;
    const i = fullName.indexOf("/");
    return `${AI_WORKSPACE}/${i < 0 ? fullName : fullName.substring(i + 1)}`;
}

/** .lx の文書を開いて編集器に入れる。keepText を渡すと編集中の文字を保つ（名前を入れ替えた・再接続した）。 */
async function openLunex(fullName, {keepText = null} = {}) {
    fullName = lunexDocName(fullName);
    if (!TextEditor.editorInstance) {
        showToast("The text editor is not ready yet.", "error");
        return false;
    }
    showLunexWorkspace(true);
    TextEditor.updateLanguage(fullName);
    if (keepText === null) LunexEditor.unbind(); // 明示的に読み込む: 同じ文書でも開き直す
    let opened;
    try {
        opened = await LunexEditor.bind(fullName, {keepText, host: lunexHost()});
    } catch (e) {
        const reason = e.reason || e.message;
        showToast(reason === "permission" ? NO_ACCESS_MESSAGE : `Could not open "${fullName}" (${reason}).`, "error");
        return false;
    }
    if (!opened) return true; // 同じ文書のまま、または別の文書へ切り替わった
    if (keepText === null && opened.restoredDraft
        && !confirm(`"${fullName}" has unsaved changes from before.\n\nOK: restore them.\nCancel: discard them and load the saved file.`)) {
        opened = {...opened, text: await LunexEditor.doc.discardAndReload(), restoredDraft: false};
    }
    if (keepText === null) TextEditor.setCode(opened.text);
    else LunexEditor.onEdit();
    sessionStorage.setItem("currentFilePath", fullName);
    if (opened.restoredDraft) {
        showToast(`Restored your unsaved changes to "${fullName}".` + (opened.staleBase ? "\nThe file was changed elsewhere since then." : ""), "warning");
    } else if (keepText !== null && opened.differsFromStored) {
        showToast(`"${fullName}" already exists. Saving will replace it.`, "warning");
    } else if (keepText === null) {
        showToast(`Loaded "${fullName}".`, "success");
    }
    return true;
}

async function saveLunex(programName) {
    programName = lunexDocName(programName);
    const doc = LunexEditor.doc;
    if (!doc || doc.docId !== programName) {
        if (!await openLunex(programName, {keepText: TextEditor.getCode()})) return;
    }
    let result = await LunexEditor.doc.save(TextEditor.getCode());
    if (!result.ok && result.reason === "conflict") {
        const overwrite = confirm(`"${programName}" was saved from somewhere else after you opened it.\n\n`
            + `OK: replace it with your version.\nCancel: keep both as they are (your text stays here as a draft).`);
        if (!overwrite) {
            showToast("Not saved. Your text is kept as a draft.", "warning");
            return;
        }
        LunexEditor.doc.acceptRevision(result.currentRevision);
        result = await LunexEditor.doc.save(TextEditor.getCode());
    }
    if (!result.ok && result.reason === "permission") {
        showToast(programName.startsWith(`${AI_WORKSPACE}/`)
            ? `Only server operators can save AI definitions ("${programName}").`
            : NO_ACCESS_MESSAGE, "error");
        return;
    }
    if (result.ok) {
        LunexEditor.replaceText(result.text);
        sessionStorage.setItem("currentFilePath", programName);
        showToast(`Saved as "${programName}"!`, "success");
        const overlay = document.getElementById('file-explorer-overlay');
        if (overlay && !overlay.classList.contains('hidden')) openExplorer();
        return;
    }
    if (result.diagnostics) LunexEditor.applyMarkers(result.diagnostics);
    const messages = {
        syntax: "Syntax error!\nPlease fix the underlined areas before saving.",
        errors: "There are errors.\nPlease fix the underlined areas before saving.",
        conflict: "Saved from somewhere else again. Not saved.",
        unknown: "No reply from the game. The save may not have happened.\nOpen the file again to check.",
        session_closed: "This tab is no longer connected. Not saved.",
    };
    showToast(messages[result.reason] || `Not saved (${result.reason}).`, "error");
}

async function bootstrap() {
    if (!isEntityMode) setupTemplates();
    bindEditorEvents();
    bindVmEvents();
    bindExplorerEvents();

    try {
        await API.connect();
    } catch (e) {
        console.error("Connection Error:", e);
        showToast("Failed to connect to Minecraft.\nPlease check if the server is running.", "error");
        return;
    }

    LunexEditor.notify = showToast;
    const payload = await API.fetchSuggestions();
    if (payload && payload.suggestions) {
        if (isEntityMode) {
            NodeEditor.init(payload);
            // .lx の文字・ブロックの編集器（PL-5）。Lua の一覧は使わない
            if (document.getElementById('editor-container')) await TextEditor.init([], payload.mcLang || "en_us");
        } else {
            await TextEditor.init(payload.suggestions, payload.mcLang || "en_us");
        }
    }

    isEditorInitialized = true;

    const linkInfo = await API.fetchLinkInfo();
    if (linkInfo) {
        document.dispatchEvent(new CustomEvent('LinkedVmChanged', {detail: linkInfo}));
    }
}

function setupTemplates() {
    const select = document.getElementById('template-select');
    if (!select) return;
    Templates.list.forEach(tpl => {
        const option = document.createElement('option');
        option.value = tpl.id;
        option.textContent = tpl.name;
        select.appendChild(option);
    });
}

function bindEditorEvents() {
    document.addEventListener('keydown', (e) => {
        if ((e.ctrlKey || e.metaKey) && e.key === 's') {
            e.preventDefault();
            const sendBtn = document.getElementById('send-btn');
            if (sendBtn) sendBtn.click();
        }
    });

    const nameInput = document.getElementById('program-name-input');
    if (nameInput && isEntityMode) {
        // .lx の名前に決まったら、その文書を開く（BT のノードの内容は Lunex Script ではないので持ち込まない）
        nameInput.addEventListener('change', () => {
            const name = normalizedNameInput();
            if (isLunexName(name)) openLunex(`${currentWorkspace}/${name}`);
            else showLunexWorkspace(false);
        });
    }
    const hostSelect = document.getElementById('lunex-host-select');
    if (hostSelect) {
        hostSelect.addEventListener('change', () => {
            const name = nameInput ? nameInput.value.trim() : "";
            if (isLunexName(name)) {
                LunexEditor.unbind();
                openLunex(`${currentWorkspace}/${name}`, {keepText: TextEditor.getCode()});
            }
        });
    }
    if (nameInput && !isEntityMode) {
        nameInput.addEventListener('input', (e) => {
            TextEditor.updateLanguage(e.target.value);
        });
        // .lx の名前に決まったら文書を開く（入力中の文字は保つ）。保存の基準の版と Java の診断はこの文書のもの。拡張子がなければ .lx（PL-6c）
        nameInput.addEventListener('change', () => {
            const name = normalizedNameInput();
            TextEditor.updateLanguage(name);
            if (isLunexName(name)) openLunex(`${currentWorkspace}/${name}`, {keepText: TextEditor.getCode()});
        });
    }

    const templateSelect = document.getElementById('template-select');
    if (templateSelect) {
        templateSelect.onchange = (e) => {
            const val = e.target.value;
            if (!val || activeLockedFile || isEntityMode) {
                e.target.value = "";
                return;
            }

            const template = Templates.list.find(t => t.id === val);
            if (template) {
                if (TextEditor.getCode().trim() !== "" && !confirm("Are you sure you want to clear the current code and load the template?")) {
                    e.target.value = "";
                    return;
                }

                const name = `untitled_${val}.lx`;
                if (nameInput) nameInput.value = name;
                clearSessionData();
                TextEditor.setCode(template.code);
                openLunex(`${currentWorkspace}/${name}`, {keepText: template.code});
                showToast("Template loaded.", "success");
            }
            e.target.value = "";
        };
    }

    const sendBtn = document.getElementById('send-btn');
    if (sendBtn) {
        sendBtn.onclick = async () => {
            const inputVal = normalizedNameInput();
            const programName = `${currentWorkspace}/${inputVal}`;

            if (!inputVal) {
                showToast("File name is not entered.\nPlease enter a name or select from Load.", "warning");
                return;
            }

            if (isLunexName(inputVal)) {
                try {
                    await saveLunex(programName);
                } catch (e) {
                    console.error("Save Error:", e);
                    showToast("Failed to save.", "error");
                }
                return;
            }

            let code = "";
            if (isEntityMode) {
                try {
                    code = NodeEditor.generateLua();
                } catch (err) {
                    console.error("Node Generation Error:", err);
                    showToast(err.message, "error");
                    return;
                }
            } else {
                if (TextEditor.hasErrors()) {
                    showToast("Syntax error!\nPlease fix the red underlined/highlighted areas before saving.", "error");
                    return;
                }
                code = TextEditor.getCode();
            }

            try {
                const res = await API.saveProgram(programName, code);
                if (res.type === "save_rejected") {
                    showToast(`Not saved: "${programName}" is not a valid file name.`, "error");
                    return;
                }
                sessionStorage.setItem("currentFilePath", programName);
                showToast(`Saved as "${programName}"!`, "success");

                const overlay = document.getElementById('file-explorer-overlay');
                if (overlay && !overlay.classList.contains('hidden')) {
                    openExplorer();
                }
            } catch (e) {
                console.error("Save Error:", e);
                showToast("Failed to save.", "error");
            }
        };
    }
}

function bindVmEvents() {
    document.addEventListener('LinkedVmChanged', async (e) => {
        while (!isEditorInitialized) {
            await new Promise(resolve => setTimeout(resolve, 50));
        }

        const data = e.detail;
        const vmLabel = document.getElementById('vm-status-label');
        const explorerBtn = document.getElementById('explorer-btn');
        const templateSelect = document.getElementById('template-select');
        const nameInput = document.getElementById('program-name-input');

        currentWorkspace = data.workspaceId || "default";
        activeLockedFile = data.lockedFile || "";
        const defaultFile = data.defaultFile || "";

        let statusText = `🖥️ VM: ${data.vmId !== "none" ? data.vmId : "Disconnected"} | 📁 ${currentWorkspace}`;
        if (isEntityMode) statusText += " (BioMob)";

        const lastVmId = sessionStorage.getItem('lastVmId');
        const isSameVm = (lastVmId === data.vmId);
        sessionStorage.setItem('lastVmId', data.vmId);

        if (!isSameVm) {
            clearSessionData();
            // 前の対象の文書は使えない（Lunex Script の下書きは文書ごとに残るので、開き直せば戻る）
            LunexEditor.unbind();
        }

        const savedPath = sessionStorage.getItem("currentFilePath");
        const hasDraft = sessionStorage.getItem("draft_code") !== null;

        const getRelativePath = (fullPath) => {
            const prefix = currentWorkspace + "/";
            if (fullPath && fullPath.startsWith(prefix)) return fullPath.substring(prefix.length);
            return fullPath;
        };

        if (activeLockedFile) {
            statusText += ` 🔒 Locked`;
            if (explorerBtn) explorerBtn.disabled = true;
            if (templateSelect) templateSelect.disabled = true;
            if (nameInput) {
                nameInput.disabled = true;
                nameInput.value = activeLockedFile;
            }

            if (vmLabel) vmLabel.textContent = statusText;

            if (!isSameVm || !hasDraft) {
                await loadSpecificProgram(`${currentWorkspace}/${activeLockedFile}`);
            } else if (nameInput && (!isEntityMode || isLunexName(nameInput.value))) {
                await resumeEditing(nameInput.value);
            }
        } else {
            if (explorerBtn) explorerBtn.disabled = false;
            if (templateSelect) templateSelect.disabled = false;
            if (nameInput) nameInput.disabled = false;

            if (isSameVm && savedPath && savedPath.startsWith(`${currentWorkspace}/`)) {
                if (nameInput) nameInput.value = getRelativePath(savedPath);
            } else if (defaultFile) {
                if (nameInput) nameInput.value = defaultFile;
            } else {
                if (nameInput) nameInput.value = "";
            }

            if (vmLabel) vmLabel.textContent = statusText;

            if (!isSameVm || !hasDraft) {
                if (nameInput && nameInput.value) {
                    await loadSpecificProgram(`${currentWorkspace}/${nameInput.value}`);
                }
            } else if (nameInput && (!isEntityMode || isLunexName(nameInput.value))) {
                await resumeEditing(nameInput.value);
            }
        }
    });

    // 対象が変わらない再接続・切り替え: 入力中の文字を保ったまま開き直す（Java 側の文書は切り替えで無効になっている）
    async function resumeEditing(name) {
        if (isLunexName(name)) {
            LunexEditor.unbind();
            await openLunex(`${currentWorkspace}/${name}`, {keepText: TextEditor.getCode()});
        } else {
            TextEditor.updateLanguage(name);
        }
    }

    document.addEventListener('EditorSessionClosed', () => {
        showToast("This editor was opened in another tab.\nThis tab no longer saves; your unsaved text is kept as a draft.", "warning");
    });

    document.addEventListener('EditorDisconnected', () => {
        showToast("Disconnected from Minecraft.\nUnsaved text is kept as a draft. Reload this page after reconnecting.", "error");
    });

    document.addEventListener('VmError', (e) => {
        if (isEntityMode) return;
        const data = e.detail;
        const lastVmId = sessionStorage.getItem('lastVmId');

        if (data.vmId === lastVmId) {
            console.error("[VM Runtime Error]", data.error);
            TextEditor.showRuntimeError(data.error);
            showToast("A runtime error occurred in the VM.", "error");
        }
    });
}

function bindExplorerEvents() {
    const explorerBtn = document.getElementById('explorer-btn');
    if (explorerBtn) {
        explorerBtn.onclick = async () => {
            if (activeLockedFile) return;
            openExplorer();
        };
    }

    const explorerCloseBtn = document.getElementById('explorer-close-btn');
    if (explorerCloseBtn) {
        explorerCloseBtn.onclick = () => {
            document.getElementById('file-explorer-overlay').classList.add('hidden');
            selectedFileInExplorer = null;
        };
    }

    const explorerNewBtn = document.getElementById('explorer-new-btn');
    if (explorerNewBtn) {
        explorerNewBtn.onclick = () => {
            document.getElementById('file-explorer-overlay').classList.add('hidden');
            createNewFile();
        };
    }

    const explorerDeleteBtn = document.getElementById('explorer-delete-btn');
    if (explorerDeleteBtn) {
        explorerDeleteBtn.onclick = async () => {
            if (!selectedFileInExplorer) {
                showToast("Please select a file to delete.", "warning");
                return;
            }
            if (confirm(`Are you sure you want to delete "${selectedFileInExplorer}"?`)) {
                try {
                    const res = await API.deleteProgram(selectedFileInExplorer);
                    if (res.type === "delete_rejected") {
                        showToast("Not deleted: invalid file name.", "error");
                        return;
                    }
                    sessionStorage.removeItem("lunex.draft:" + selectedFileInExplorer);
                    showToast("File deleted.", "success");

                    const currentPath = sessionStorage.getItem("currentFilePath");
                    if (currentPath === selectedFileInExplorer) {
                        createNewFile();
                    }
                    openExplorer();
                } catch (e) {
                    console.error("Delete Error:", e);
                    showToast("Failed to delete.", "error");
                }
            }
        };
    }
}

async function openExplorer() {
    const overlay = document.getElementById('file-explorer-overlay');
    const treeDiv = document.getElementById('file-tree');

    if (!overlay || !treeDiv) return;

    overlay.classList.remove('hidden');
    treeDiv.innerHTML = "<div style='color:#fff; padding:10px;'>Loading...</div>";
    selectedFileInExplorer = null;

    try {
        const filesMap = await API.fetchFiles();
        treeDiv.innerHTML = "";

        if (filesMap[currentWorkspace]) {
            const wsDiv = document.createElement('div');
            wsDiv.className = 'tree-workspace';
            wsDiv.textContent = `📁 Workspace: ${currentWorkspace}`;
            treeDiv.appendChild(wsDiv);

            const files = filesMap[currentWorkspace];
            const filteredFiles = files.filter(f => !f.endsWith('.lifespan'));

            if (filteredFiles.length === 0) {
                const emptyDiv = document.createElement('div');
                emptyDiv.className = 'tree-file empty';
                emptyDiv.textContent = "  (Empty)";
                treeDiv.appendChild(emptyDiv);
            } else {
                const fileTree = {};

                filteredFiles.sort().forEach(f => {
                    const parts = f.split('/');
                    let currentLevel = fileTree;
                    parts.forEach((part, index) => {
                        if (!currentLevel[part]) {
                            currentLevel[part] = (index === parts.length - 1) ? null : {};
                        }
                        currentLevel = currentLevel[part];
                    });
                });

                const renderTree = (treeNode, parentElement, pathPrefix = "") => {
                    for (const key of Object.keys(treeNode).sort()) {
                        const isFile = treeNode[key] === null;
                        const itemDiv = document.createElement('div');

                        if (isFile) {
                            itemDiv.className = 'tree-file';
                            itemDiv.textContent = `📄 ${key}`;

                            itemDiv.onclick = (e) => {
                                e.stopPropagation();
                                document.querySelectorAll('.tree-file').forEach(el => el.classList.remove('selected'));
                                itemDiv.classList.add('selected');

                                const relativePath = `${pathPrefix}${key}`;
                                selectedFileInExplorer = `${currentWorkspace}/${relativePath}`;
                            };

                            itemDiv.ondblclick = async (e) => {
                                e.stopPropagation();
                                overlay.classList.add('hidden');

                                const relativePath = `${pathPrefix}${key}`;
                                const fullName = `${currentWorkspace}/${relativePath}`;

                                const nameInput = document.getElementById('program-name-input');
                                if (nameInput) nameInput.value = relativePath;

                                await loadSpecificProgram(fullName);
                            };

                            parentElement.appendChild(itemDiv);
                        } else {
                            itemDiv.className = 'tree-folder closed';
                            itemDiv.textContent = `📁 ${key}`;

                            const childrenContainer = document.createElement('div');
                            childrenContainer.className = 'tree-folder-children hidden';

                            itemDiv.onclick = (e) => {
                                e.stopPropagation();
                                const isClosed = itemDiv.classList.contains('closed');
                                if (isClosed) {
                                    itemDiv.classList.remove('closed');
                                    itemDiv.classList.add('open');
                                    itemDiv.textContent = `📂 ${key}`;
                                    childrenContainer.classList.remove('hidden');
                                } else {
                                    itemDiv.classList.remove('open');
                                    itemDiv.classList.add('closed');
                                    itemDiv.textContent = `📁 ${key}`;
                                    childrenContainer.classList.add('hidden');
                                }
                            };

                            parentElement.appendChild(itemDiv);
                            parentElement.appendChild(childrenContainer);
                            renderTree(treeNode[key], childrenContainer, `${pathPrefix}${key}/`);
                        }
                    }
                };

                const rootContainer = document.createElement('div');
                rootContainer.style.marginLeft = "10px";
                renderTree(fileTree, rootContainer);
                treeDiv.appendChild(rootContainer);
            }
        } else {
            treeDiv.innerHTML = `<div style='color:#f55; padding:10px;'>Workspace "${currentWorkspace}" not found.</div>`;
        }
    } catch (e) {
        console.error("Explorer Load Error:", e);
        treeDiv.innerHTML = "<div style='color:#f55; padding:10px;'>Load failed</div>";
    }
}

async function loadSpecificProgram(fullName) {
    if (isLunexName(fullName)) {
        await openLunex(fullName);
        return;
    }
    try {
        const data = await API.loadProgram(fullName);

        if (data.content !== undefined) {
            if (isEntityMode) {
                showLunexWorkspace(false);
                NodeEditor.loadLua(data.content);
            } else {
                TextEditor.setCode(data.content);
                TextEditor.updateLanguage(fullName);
            }

            sessionStorage.setItem("currentFilePath", fullName);
            console.log(`[Load] Loaded file: ${fullName}`);
            showToast(`Loaded "${fullName}".`, "success");
        } else {
            showToast(`"${fullName}" not found.`, "error");
        }
    } catch (e) {
        console.error("Program Load Error:", e);
        showToast("Failed to load file.", "error");
    }
}

document.addEventListener("DOMContentLoaded", bootstrap);