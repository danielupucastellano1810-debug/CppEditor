#include "editor_core.h"
#include <sstream>

EditorCore::EditorCore() {
    lines_.push_back("");
}

void EditorCore::rebuildFromString(const std::string& text) {
    lines_.clear();
    std::istringstream iss(text);
    std::string line;
    while (std::getline(iss, line)) {
        lines_.push_back(line);
    }
    // Si el texto termina con newline, getline no añade línea vacía final
    if (!text.empty() && text.back() == '\n') {
        lines_.push_back("");
    }
    if (lines_.empty()) {
        lines_.push_back("");
    }
}

std::string EditorCore::joinLines() const {
    std::string result;
    for (size_t i = 0; i < lines_.size(); ++i) {
        result += lines_[i];
        if (i + 1 < lines_.size()) {
            result += '\n';
        }
    }
    return result;
}

void EditorCore::setText(const std::string& text) {
    rebuildFromString(text);
}

std::string EditorCore::getText() const {
    return joinLines();
}

int EditorCore::getLineCount() const {
    return static_cast<int>(lines_.size());
}

std::string EditorCore::getLine(int index) const {
    if (index < 0 || index >= static_cast<int>(lines_.size())) {
        return "";
    }
    return lines_[index];
}

int EditorCore::length() const {
    int total = 0;
    for (const auto& line : lines_) {
        total += static_cast<int>(line.size()) + 1; // +1 por newline
    }
    return total > 0 ? total - 1 : 0;
}

void EditorCore::insertText(int position, const std::string& text) {
    // Implementación simplificada: reconstruye desde string completo
    std::string current = joinLines();
    if (position < 0) position = 0;
    if (position > static_cast<int>(current.size())) position = current.size();
    current.insert(position, text);
    rebuildFromString(current);
}

void EditorCore::deleteRange(int start, int len) {
    std::string current = joinLines();
    if (start < 0) start = 0;
    if (start >= static_cast<int>(current.size())) return;
    if (len < 0) len = 0;
    current.erase(start, len);
    rebuildFromString(current);
}
