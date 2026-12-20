#include "editor_core.h"
#include <algorithm>
#include <cctype>
#include <sstream>
#include <unordered_map>
#include <unordered_set>

namespace {

struct SuggestionEntry {
    std::string insertText;
    std::string label;
    std::string detail;
    int score;
};

std::string toLowerAscii(std::string s) {
    for (char& c : s) {
        c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
    }
    return s;
}

bool startsWithAscii(const std::string& s, const std::string& prefix) {
    return s.size() >= prefix.size() && s.compare(0, prefix.size(), prefix) == 0;
}

std::string formatStdSymbol(
    const std::string& name,
    bool explicitStdPrefix,
    bool hasUsingStdNamespace,
    const std::unordered_set<std::string>& usingStdSymbols
) {
    if (explicitStdPrefix) return name;
    if (hasUsingStdNamespace || usingStdSymbols.count(name) > 0) return name;
    return "std::" + name;
}

} // namespace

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

std::vector<std::string> EditorCore::suggest(
    const std::string& text,
    int cursor,
    const std::vector<std::string>& externalSymbols
) const {
    const std::string& source = text.empty() ? joinLines() : text;
    int safeCursor = std::max(0, std::min(static_cast<int>(source.size()), cursor));
    std::string prefixText = source.substr(0, static_cast<size_t>(safeCursor));

    bool hasUsingStdNamespace =
        source.find("using namespace std;") != std::string::npos ||
        source.find("using namespace std ;") != std::string::npos;
    std::unordered_set<std::string> usingStdSymbols;
    std::unordered_set<std::string> includedHeaders;
    std::unordered_map<std::string, std::string> varTypes;
    std::unordered_set<std::string> fileSymbols;

    // #include <...>
    size_t pos = 0;
    while ((pos = source.find("#include", pos)) != std::string::npos) {
        size_t eol = source.find('\n', pos);
        std::string line = source.substr(pos, eol == std::string::npos ? std::string::npos : eol - pos);
        auto lt = line.find('<');
        auto gt = line.find('>', lt == std::string::npos ? 0 : lt + 1);
        if (lt != std::string::npos && gt != std::string::npos) {
            includedHeaders.insert(line.substr(lt + 1, gt - lt - 1));
        }
        pos = eol == std::string::npos ? source.size() : eol + 1;
    }

    // using std::simbolo;
    pos = 0;
    while ((pos = source.find("using std::", pos)) != std::string::npos) {
        pos += 11;
        size_t end = pos;
        while (end < source.size() &&
               (std::isalnum(static_cast<unsigned char>(source[end])) || source[end] == '_')) {
            ++end;
        }
        if (end > pos) usingStdSymbols.insert(source.substr(pos, end - pos));
        pos = end;
    }

    // Tipos simples de variables locales/globales
    static const std::vector<std::string> knownTypes = {
        "vector", "string", "string_view", "array", "map", "unordered_map", "set"
    };
    for (const auto& t : knownTypes) {
        size_t p = 0;
        while ((p = source.find(t, p)) != std::string::npos) {
            size_t i = p + t.size();
            if (i < source.size() && source[i] == '<') {
                int depth = 0;
                while (i < source.size()) {
                    if (source[i] == '<') ++depth;
                    else if (source[i] == '>') {
                        --depth;
                        if (depth == 0) { ++i; break; }
                    }
                    ++i;
                }
            }
            while (i < source.size() && std::isspace(static_cast<unsigned char>(source[i]))) ++i;
            if (i < source.size() && source[i] == '&') ++i;
            while (i < source.size() && std::isspace(static_cast<unsigned char>(source[i]))) ++i;
            size_t startName = i;
            while (i < source.size() &&
                   (std::isalnum(static_cast<unsigned char>(source[i])) || source[i] == '_')) {
                ++i;
            }
            if (i > startName) {
                varTypes[source.substr(startName, i - startName)] = t;
            }
            p = i;
        }
    }

    // Símbolos del archivo actual
    size_t i = 0;
    while (i < source.size()) {
        if (std::isalpha(static_cast<unsigned char>(source[i])) || source[i] == '_') {
            size_t s = i++;
            while (i < source.size() &&
                   (std::isalnum(static_cast<unsigned char>(source[i])) || source[i] == '_')) {
                ++i;
            }
            std::string sym = source.substr(s, i - s);
            if (sym.size() >= 2) fileSymbols.insert(sym);
        } else {
            ++i;
        }
    }

    size_t tokEnd = prefixText.size();
    size_t tokStart = tokEnd;
    while (tokStart > 0 &&
           (std::isalnum(static_cast<unsigned char>(prefixText[tokStart - 1])) ||
            prefixText[tokStart - 1] == '_')) {
        --tokStart;
    }
    std::string query = prefixText.substr(tokStart, tokEnd - tokStart);
    std::string beforeTok = prefixText.substr(0, tokStart);

    bool afterDoubleColonStd =
        beforeTok.size() >= 5 && beforeTok.compare(beforeTok.size() - 5, 5, "std::") == 0;
    bool afterDot = !beforeTok.empty() && beforeTok.back() == '.';
    bool afterArrow =
        beforeTok.size() >= 2 && beforeTok.compare(beforeTok.size() - 2, 2, "->") == 0;

    std::vector<SuggestionEntry> results;
    std::string lowerQuery = toLowerAscii(query);

    if (afterDot || afterArrow) {
        size_t objEnd = afterArrow ? beforeTok.size() - 2 : beforeTok.size() - 1;
        size_t objStart = objEnd;
        while (objStart > 0 &&
               (std::isalnum(static_cast<unsigned char>(beforeTok[objStart - 1])) ||
                beforeTok[objStart - 1] == '_')) {
            --objStart;
        }
        std::string objName = beforeTok.substr(objStart, objEnd - objStart);
        auto it = varTypes.find(objName);
        std::string type = it != varTypes.end() ? it->second : "";

        std::vector<std::pair<std::string, std::string>> members;
        if (type == "vector" || type == "array") {
            members = {
                {"push_back", "void(const T&)"}, {"emplace_back", "T&"}, {"size", "size_t()"},
                {"empty", "bool()"}, {"clear", "void()"}, {"front", "T&"}, {"back", "T&"},
                {"begin", "iterator()"}, {"end", "iterator()"}
            };
        } else if (type == "string" || type == "string_view") {
            members = {
                {"size", "size_t()"}, {"length", "size_t()"}, {"empty", "bool()"},
                {"substr", "string(pos, len)"}, {"find", "size_t(str)"}, {"append", "string&"},
                {"c_str", "const char*()"}, {"clear", "void()"}
            };
        }
        for (const auto& m : members) {
            if (query.empty() || startsWithAscii(toLowerAscii(m.first), lowerQuery)) {
                results.push_back({m.first, m.first, m.second, 100});
            }
        }
    } else {
        struct StdEntry {
            const char* name;
            const char* header;
            const char* kind;
        };
        static const StdEntry catalog[] = {
            {"cout", "iostream", "stream"}, {"cin", "iostream", "stream"},
            {"cerr", "iostream", "stream"}, {"endl", "iostream", "manip"},
            {"string", "string", "type"}, {"string_view", "string_view", "type"},
            {"vector", "vector", "container"}, {"array", "array", "container"},
            {"map", "map", "container"}, {"set", "set", "container"},
            {"sort", "algorithm", "func"}, {"find", "algorithm", "func"},
            {"min", "algorithm", "func"}, {"max", "algorithm", "func"},
            {"move", "utility", "func"}, {"make_unique", "memory", "func"},
            {"make_shared", "memory", "func"}
        };

        for (const auto& entry : catalog) {
            bool headerIncluded = includedHeaders.count(entry.header) > 0;
            std::string insertText = formatStdSymbol(
                entry.name, afterDoubleColonStd, hasUsingStdNamespace, usingStdSymbols
            );
            std::string matchTarget = afterDoubleColonStd ? entry.name : insertText;

            if (query.empty() && !afterDoubleColonStd) continue;
            if (!query.empty() &&
                !startsWithAscii(toLowerAscii(entry.name), lowerQuery) &&
                !startsWithAscii(toLowerAscii(matchTarget), lowerQuery)) {
                continue;
            }
            int score = headerIncluded ? 85 : 40;
            if (afterDoubleColonStd) score += 20;
            results.push_back({
                insertText,
                insertText,
                std::string(entry.kind) + " <" + entry.header + ">",
                score
            });
        }

        if (!afterDoubleColonStd && !query.empty()) {
            for (const auto& sym : fileSymbols) {
                if (sym != query && startsWithAscii(toLowerAscii(sym), lowerQuery)) {
                    results.push_back({sym, sym, "symbol", 75});
                }
            }
            for (const auto& ext : externalSymbols) {
                if (ext != query &&
                    fileSymbols.count(ext) == 0 &&
                    startsWithAscii(toLowerAscii(ext), lowerQuery)) {
                    results.push_back({ext, ext, "workspace", 70});
                }
            }
        }
    }

    std::sort(results.begin(), results.end(), [](const SuggestionEntry& a, const SuggestionEntry& b) {
        if (a.score != b.score) return a.score > b.score;
        return a.label < b.label;
    });
    if (results.size() > 24) results.resize(24);

    std::vector<std::string> packed;
    packed.reserve(results.size());
    for (const auto& r : results) {
        packed.push_back(r.insertText + "|" + r.label + "|" + r.detail);
    }
    return packed;
}
