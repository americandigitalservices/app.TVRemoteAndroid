APP_NAME := DansTVRemote
PACKAGE_ID := com.americandigitalservices.DansTVRemote
NAMESPACE_ID := com.americandigitalservices.danstvremote
DEBUG_PACKAGE_ID := $(PACKAGE_ID).debug
VERSION ?= 1.17.0
JAVA_HOME ?= /Library/Java/JavaVirtualMachines/temurin-21.jdk/Contents/Home
ANDROID_HOME ?= $(HOME)/Library/Android/sdk
export JAVA_HOME
export ANDROID_HOME

GRADLE := ./gradlew -PVERSION_NAME=$(VERSION)

.DEFAULT_GOAL := help
.PHONY: help build build-wear test lint deploy deploy-wear deploy-release release-apk release-aab release-wear-apk release-wear-aab release publish clean

## Show available make commands
help:
	@echo "Dan's TV Remote for Android — Available make targets:"
	@echo ""
	@awk 'BEGIN { desc = "" } \
		/^## / { desc = substr($$0, 4); next } \
		/^[a-zA-Z0-9_-]+:/ { \
			target = substr($$1, 1, length($$1) - 1); \
			if (desc != "") { printf "  make %-16s %s\n", target, desc; desc = "" } \
		}' $(MAKEFILE_LIST)
	@echo ""
	@echo "Examples:"
	@echo "  make test"
	@echo "  make build"
	@echo "  make build-wear"
	@echo "  make deploy"
	@echo "  make release VERSION=1.0.0"

## Build phone/tablet debug APK
build:
	$(GRADLE) :app:assembleDebug

## Build Wear OS debug APK
build-wear:
	$(GRADLE) :wear:assembleDebug

## Run all JUnit unit tests (:core, :app, :wear)
test:
	$(GRADLE) :core:testDebugUnitTest :app:testDebugUnitTest :wear:testDebugUnitTest

## Run Android Lint checks (:core, :app, :wear)
lint:
	$(GRADLE) :core:lintDebug :app:lintDebug :wear:lintDebug

## Build debug APK and install/launch on connected Android device or emulator via adb
deploy: build
	adb install -r app/build/outputs/apk/debug/app-debug.apk
	adb shell am start -n $(DEBUG_PACKAGE_ID)/$(NAMESPACE_ID).MainActivity

## Build Wear OS debug APK and install/launch on connected Wear OS emulator or watch via adb
deploy-wear: build-wear
	adb install -r wear/build/outputs/apk/debug/wear-debug.apk
	adb shell am start -n $(DEBUG_PACKAGE_ID)/$(NAMESPACE_ID).wear.WearMainActivity

## Build signed release APK and install/launch on connected Android device via adb
deploy-release: release-apk
	adb install -r "dist/$(APP_NAME)-$(VERSION).apk"
	adb shell am start -n $(PACKAGE_ID)/$(NAMESPACE_ID).MainActivity

## Build release APK into dist/
release-apk:
	$(GRADLE) :app:assembleRelease
	@mkdir -p dist
	@APK=$$(ls app/build/outputs/apk/release/*.apk | head -n 1); \
	cp "$$APK" "dist/$(APP_NAME)-$(VERSION).apk"; \
	(cd dist && shasum -a 256 "$(APP_NAME)-$(VERSION).apk" > "$(APP_NAME)-$(VERSION).apk.sha256"); \
	ls -lh "dist/$(APP_NAME)-$(VERSION).apk"

## Build Play Store AAB bundle into dist/
release-aab:
	$(GRADLE) :app:bundleRelease
	@mkdir -p dist
	@cp app/build/outputs/bundle/release/app-release.aab "dist/$(APP_NAME)-$(VERSION).aab"
	@ls -lh "dist/$(APP_NAME)-$(VERSION).aab"

## Build Wear OS release APK into dist/
release-wear-apk:
	$(GRADLE) :wear:assembleRelease
	@mkdir -p dist
	@APK=$$(ls wear/build/outputs/apk/release/*.apk | head -n 1); \
	cp "$$APK" "dist/$(APP_NAME)-Wear-$(VERSION).apk"; \
	(cd dist && shasum -a 256 "$(APP_NAME)-Wear-$(VERSION).apk" > "$(APP_NAME)-Wear-$(VERSION).apk.sha256"); \
	ls -lh "dist/$(APP_NAME)-Wear-$(VERSION).apk"

## Build Wear OS Play Store AAB bundle into dist/
release-wear-aab:
	$(GRADLE) :wear:bundleRelease
	@mkdir -p dist
	@cp wear/build/outputs/bundle/release/wear-release.aab "dist/$(APP_NAME)-Wear-$(VERSION).aab"
	@ls -lh "dist/$(APP_NAME)-Wear-$(VERSION).aab"

## Build phone/tablet + Wear OS release APKs and Play Store AABs
release: release-apk release-aab release-wear-apk release-wear-aab

## Tag and publish phone/tablet + Wear OS release APKs + SHA-256 to GitHub Releases
publish: release-apk release-wear-apk
	@command -v gh >/dev/null 2>&1 || { echo "Error: gh CLI required"; exit 1; }
	@TAG="v$(VERSION)"; \
	if ! git rev-parse -q --verify "refs/tags/$$TAG" >/dev/null 2>&1; then \
		git tag -a "$$TAG" -m "Release $$TAG"; \
	fi; \
	git push origin HEAD; \
	git push origin "$$TAG"; \
	ASSETS="dist/$(APP_NAME)-$(VERSION).apk dist/$(APP_NAME)-$(VERSION).apk.sha256 dist/$(APP_NAME)-Wear-$(VERSION).apk dist/$(APP_NAME)-Wear-$(VERSION).apk.sha256"; \
	if gh release view "$$TAG" >/dev/null 2>&1; then \
		gh release upload "$$TAG" $$ASSETS --clobber; \
	else \
		gh release create "$$TAG" $$ASSETS \
			--title "Dan's TV Remote for Android $$TAG" --generate-notes; \
	fi

## Remove gitignored build artifacts and reset working tree to HEAD
clean:
	git clean -ffXd && git reset --hard HEAD
