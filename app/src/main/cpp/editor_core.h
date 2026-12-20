#ifndef EDITOR_CORE_H
#define EDITOR_CORE_H

#include <string>
#include <vector>

/**
 * Núcleo del editor: almacena el texto como una lista de líneas.
 * Diseñado para crecer hacia undo/redo y resaltado de sintaxis.
 */
class EditorCore {
public:
    EditorCore();

    // Operaciones básicas de texto
    void setText(const std::string& text);
    std::string getText() const;

    // Manipulación por líneas (preparado para resaltado futuro)
    int getLineCount() const;
    std::string getLine(int index) const;

    // Inserción/eliminación (base para undo/redo)
    void insertText(int position, const std::string& text);
    void deleteRange(int start, int length);

    // Longitud total
    int length() const;

    // Autocompletado offline (std, headers, using, miembros y símbolos externos)
    std::vector<std::string> suggest(
        const std::string& text,
        int cursor,
        const std::vector<std::string>& externalSymbols = {}
    ) const;

private:
    std::vector<std::string> lines_;
    void rebuildFromString(const std::string& text);
    std::string joinLines() const;
};

#endif // EDITOR_CORE_H
