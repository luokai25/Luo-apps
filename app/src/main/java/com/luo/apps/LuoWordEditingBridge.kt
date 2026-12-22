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
            if (!selection || selection.isCollapsed || selection.rangeCount === 0) return;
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
            if (event.target && event.target.closest && event.target.closest(".odr-editor-toolbar")) return;
            if (event.target && event.target.closest && event.target.closest("[contenteditable='true']")) {
              rememberSelection();
            }
          }, true);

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
        })();
    """.trimIndent()
}
