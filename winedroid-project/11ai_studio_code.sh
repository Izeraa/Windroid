#!/bin/bash
git init
git add -A
git commit -m "remake"
git remote add origin https://github.com/Izeraa/WineDroid.git
git branch -M main
git push -u origin main
