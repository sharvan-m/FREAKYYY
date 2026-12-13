package com.freaky.assistant;

interface IFreakyShellService {
    void destroy() = 16777114;
    String exec(String command) = 1;
}
