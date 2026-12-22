package com.luo.apps

/**
 * Keeps the browser's text selection alive while the user taps Luo Word's native
 * contextual controls. Every action is still delegated to the format adapter,
 * so edits remain in the document operation log and can be undone/exported.
 */
internal object LuoWordEditingBridge {
    val installScript = """
        (function () {
          if (window.luoWordActions) return;
          var savedRange = null;

          function rememberSelection() {
            var selection = window.getSelection();
            if (!selection || selection.rangeCount === 0) return;
            savedRange = selection.getRangeAt(0).cloneRange();
          }

          function restoreSelection() {
            if (!savedRange) return;
            try {
              var selection = window.getSelection();
              selection.removeAllRanges();
              selection.addRange(savedRange);
            } catch (error) {
              savedRange = null;
            }
          }

          document.addEventListener("selectionchange", rememberSelection);
          document.addEventListener("pointerdown", function (event) {
            if (event.target && event.target.closest && event.target.closest("#luo-word-context-toolbar")) return;
            if (event.target && event.target.closest && event.target.closest("[contenteditable='true']")) {
              rememberSelection();
            }
          }, true);

          function installContextToolbar() {
            var toolbar = document.createElement("div");
            toolbar.id = "luo-word-context-toolbar";
            toolbar.style.cssText =
              "position:fixed;display:none;align-items:center;flex-wrap:wrap;gap:4px;padding:6px;" +
              "background:rgba(9,13,20,.97);border:1px solid #60738a;border-radius:12px;" +
              "box-shadow:0 8px 28px #0009;z-index:2147483647;max-width:calc(100vw - 16px);";
            function addButton(label, action) {
              var button = document.createElement("button");
              button.type = "button";
              button.textContent = label;
              button.style.cssText =
                "min-width:34px;height:32px;padding:0 9px;border:1px solid #35485e;" +
                "border-radius:8px;background:#182433;color:#e5edf7;font:600 12px system-ui;";
              button.addEventListener("pointerdown", function (event) {
                event.preventDefault();
                event.stopPropagation();
                rememberSelection();
              });
              button.addEventListener("click", function (event) {
                event.preventDefault();
                event.stopPropagation();
                action();
                toolbar.style.display = "none";
              });
              toolbar.appendChild(button);
            }
            addButton("B", function () { window.luoWordActions.toggle("bold"); });
            addButton("I", function () { window.luoWordActions.toggle("italic"); });
            addButton("U", function () { window.luoWordActions.toggle("underline"); });
            addButton("S", function () { window.luoWordActions.toggle("strikethrough"); });
            addButton("H", function () { window.luoWordActions.format({ highlight: "#fff176" }); });
            addButton("12", function () { window.luoWordActions.format({ size: "12pt" }); });
            addButton("16", function () { window.luoWordActions.format({ size: "16pt" }); });
            addButton("20", function () { window.luoWordActions.format({ size: "20pt" }); });
            addButton("Arial", function () { window.luoWordActions.format({ font: "Arial" }); });
            addButton("Blue", function () { window.luoWordActions.format({ color: "#2878c8" }); });
            addButton("Left", function () { window.luoWordActions.format({ align: "left" }); });
            addButton("Center", function () { window.luoWordActions.format({ align: "center" }); });
            addButton("Justify", function () { window.luoWordActions.format({ align: "justify" }); });
            addButton("×", function () { window.luoWordActions.deleteSelection(); });
            document.body.appendChild(toolbar);

            function position() {
              var selection = window.getSelection();
              if (!selection || selection.isCollapsed || selection.rangeCount === 0) {
                toolbar.style.display = "none";
                return;
              }
              rememberSelection();
              var rect = selection.getRangeAt(0).getBoundingClientRect();
              if (!rect || rect.width === 0 || rect.height === 0) {
                toolbar.style.display = "none";
                return;
              }
              toolbar.style.display = "flex";
              var left = rect.left + rect.width / 2 - toolbar.offsetWidth / 2;
              toolbar.style.left = Math.max(8, Math.min(window.innerWidth - toolbar.offsetWidth - 8, left)) + "px";
              toolbar.style.top = Math.max(8, rect.top - toolbar.offsetHeight - 8) + "px";
            }
            document.addEventListener("selectionchange", function () { window.requestAnimationFrame(position); });
            window.addEventListener("scroll", position, true);
            window.addEventListener("resize", position);
          }

          window.luoWordActions = {
            toggle: function (property) {
              restoreSelection();
              return window.odr && odr.editing ? odr.editing.toggle(property) : false;
            },
            format: function (style) {
              restoreSelection();
              return window.odr && odr.editing ? odr.editing.format(style || {}) : false;
            },
            run: function (name, argument) {
              restoreSelection();
              if (!window.odr || !odr.editing || typeof odr.editing[name] !== "function") return false;
              return odr.editing[name](argument);
            },
            replace: function (text) {
              restoreSelection();
              if (!window.getSelection || window.getSelection().isCollapsed) return false;
              return document.execCommand("insertText", false, String(text));
            },
            deleteSelection: function () {
              restoreSelection();
              if (!window.getSelection || window.getSelection().isCollapsed) return false;
              return document.execCommand("delete", false, null);
            },
            insertComment: function (text, author) {
              restoreSelection();
              return window.odr && odr.editing
                ? odr.editing.insertComment({ text: String(text), author: String(author || "Luo") })
                : false;
            },
            clearSelection: function () {
              savedRange = null;
              if (window.getSelection) window.getSelection().removeAllRanges();
            }
          };
          installContextToolbar();
        })();
    """.trimIndent()
}
