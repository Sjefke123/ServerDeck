#!/usr/bin/env bash
# Naam van de nieuwste uitgave. Een testcomputer van GitHub heeft soms even geen internet: dan nog een paar keer proberen.
for _ in 1 2 3 4 5 6 7 8; do tag=$(gh api "repos/$GH_REPO/releases/latest" --jq .tag_name) && [ -n "$tag" ] && { echo "$tag"; exit 0; }; sleep 20; done
echo "De nieuwste uitgave is niet op te vragen" >&2; exit 1
