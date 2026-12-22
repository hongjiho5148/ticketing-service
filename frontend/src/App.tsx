import { lazy, Suspense } from "react";
import { Navigate, Route, Routes } from "react-router-dom";
import { Footer } from "./components/Footer";
import { Header } from "./components/Header";
import { ProtectedRoute } from "./components/ProtectedRoute";
import { TextRowsSkeleton } from "./components/Skeleton";
import { EventListPage } from "./pages/EventListPage";

// 목록 페이지만 처음부터 싣고 나머지는 처음 들어갈 때 내려받는다. 결제 SDK와 QR 라이브러리가 첫 화면 번들에 끼지 않는다.
const AccountPage = lazy(() => import("./pages/AccountPage").then((m) => ({ default: m.AccountPage })));
const ContactPage = lazy(() => import("./pages/ContactPage").then((m) => ({ default: m.ContactPage })));
const EventCalendarPage = lazy(() => import("./pages/EventCalendarPage").then((m) => ({ default: m.EventCalendarPage })));
const EventDetailPage = lazy(() => import("./pages/EventDetailPage").then((m) => ({ default: m.EventDetailPage })));
const LoginPage = lazy(() => import("./pages/LoginPage").then((m) => ({ default: m.LoginPage })));
const MyTicketsPage = lazy(() => import("./pages/MyTicketsPage").then((m) => ({ default: m.MyTicketsPage })));
const NotFoundPage = lazy(() => import("./pages/NotFoundPage").then((m) => ({ default: m.NotFoundPage })));
const OAuth2RedirectPage = lazy(() => import("./pages/OAuth2RedirectPage").then((m) => ({ default: m.OAuth2RedirectPage })));
const PrivacyPage = lazy(() => import("./pages/PrivacyPage").then((m) => ({ default: m.PrivacyPage })));
const SignupPage = lazy(() => import("./pages/SignupPage").then((m) => ({ default: m.SignupPage })));
const TermsPage = lazy(() => import("./pages/TermsPage").then((m) => ({ default: m.TermsPage })));
const TransfersPage = lazy(() => import("./pages/TransfersPage").then((m) => ({ default: m.TransfersPage })));
const WishlistPage = lazy(() => import("./pages/WishlistPage").then((m) => ({ default: m.WishlistPage })));

function App() {
  return (
    <>
      <Header />
      <main className="main">
        <Suspense fallback={<TextRowsSkeleton rows={6} />}>
        <Routes>
          <Route path="/" element={<EventListPage />} />
          <Route path="/calendar" element={<EventCalendarPage />} />
          <Route path="/events/:eventId" element={<EventDetailPage />} />
          <Route path="/login" element={<LoginPage />} />
          <Route path="/signup" element={<SignupPage />} />
          <Route path="/oauth2/redirect" element={<OAuth2RedirectPage />} />
          <Route path="/terms" element={<TermsPage />} />
          <Route path="/privacy" element={<PrivacyPage />} />
          <Route path="/contact" element={<ContactPage />} />
          <Route path="/orders" element={<Navigate to="/tickets?tab=orders" replace />} />
          <Route
            path="/account"
            element={
              <ProtectedRoute>
                <AccountPage />
              </ProtectedRoute>
            }
          />
          <Route
            path="/tickets"
            element={
              <ProtectedRoute>
                <MyTicketsPage />
              </ProtectedRoute>
            }
          />
          <Route
            path="/transfers"
            element={
              <ProtectedRoute>
                <TransfersPage />
              </ProtectedRoute>
            }
          />
          <Route
            path="/wishlist"
            element={
              <ProtectedRoute>
                <WishlistPage />
              </ProtectedRoute>
            }
          />
          <Route path="*" element={<NotFoundPage />} />
        </Routes>
        </Suspense>
      </main>
      <Footer />
    </>
  );
}

export default App;
